package dev.dextablet;

import android.app.*;
import android.content.*;
import android.database.Cursor;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.hardware.usb.*;
import android.net.Uri;
import android.os.*;
import android.provider.*;
import android.view.*;
import android.widget.*;
import dev.dextablet.core.*;
import java.io.*;
import java.util.*;

public final class MainActivity extends Activity implements TextureView.SurfaceTextureListener {
    private static final String USB_PERMISSION="dev.dextablet.USB_PERMISSION";
    private static final int UPLOAD=40,DOWNLOAD=41,TREE=42;
    private static final int BUTTON_CODE=10000;
    private static final int BG=0xff101722,PANEL=0xff1b2738,INK=0xfff4f7fc,MUTED=0xffaebdd1,ACCENT=0xff60e5ca;
    private UsbManager usbManager;
    private TabletCapabilities tabletCapabilities;
    private String compatibilityIssue;
    private final ArrayList<UsbDevice> devices=new ArrayList<>();
    private Spinner deviceChoice,qualityChoice,modeChoice;
    private CheckBox audioChoice,hidChoice;
    private TextView status,screenLabel;
    private Button connect,refresh,stop;
    private View setupPanel;
    private LinearLayout toolsBar;
    private FrameLayout viewer;
    private TextureView texture;
    private Surface surface;
    private SurfaceTexture retainedTexture;
    private DexSession session;
    private UsbDevice selected;
    private DexSession.Config pendingConfig;
    private final HidKeyboard keyboard=new HidKeyboard();
    private final Set<Integer> sdkKeys=new HashSet<>();
    private final Set<Integer> forwardedKeys=new HashSet<>();
    private int generation;
    private int remoteWidth=1920,remoteHeight=1280;
    private boolean busy,picker,forwardInput,usingHid=true,muted,dialogOpen;
    private final TouchState touches=new TouchState(this::send);
    private final GamePad pad=new GamePad(touches);
    private final Runnable endSwipe=pad::stopLook;
    private final QuickStart quickStart=new QuickStart();
    private final Runnable startAttached=this::tryQuickStart;
    private final AdaptiveQuality pressure=new AdaptiveQuality();
    private final Runnable fitDisplay=this::resizeDesktop;
    private int lastResizeW,lastResizeH,adjustments;
    private DexSession.Config reduced;
    private boolean restoreFull,restoreMute;
    private long adaptAfter;
    private int mouseButtons,lastX,lastY,bindKey;
    private boolean fullScreen,resumed,autoAttempt,sessionDisplayed;
    private String profileKey;
    private final ReconnectPolicy retry=new ReconnectPolicy();
    private boolean restoringChoices,ignoreBindingClick;
    private DeviceProfile options=new DeviceProfile();
    private LinearLayout root;
    private TextView title,hud;
    private View toolbarFrame;
    private Button leaveFull,advanced;
    private CheckBox reconnectChoice,lowChoice,statsChoice,quickChoice,adaptiveChoice,resizeChoice;
    private long clipboardUntil;
    private AlertDialog activeDialog,subDialog;
    private final Runnable updateStats=new Runnable(){
        @Override public void run(){
            if(session==null||!sessionDisplayed||!session.isReady()){hud.setVisibility(View.GONE);return;}
            hud.setVisibility(options.stats?View.VISIBLE:View.GONE);
            if(options.stats)hud.setText(String.format(Locale.ROOT,"%s\n%d × %d · %.1f Mbps%s",
                    session.performance(),remoteWidth,remoteHeight,pendingConfig.bitRate/1e6,
                    options.game?" · "+options.games.name():""));
            if(options.adaptive)checkQuality();
            main.postDelayed(this,1000);
        }
    };
    private final Runnable tryReconnect=this::reconnect;
    private final ArrayList<String> downloadPaths=new ArrayList<>();
    private final java.util.concurrent.ExecutorService documents=java.util.concurrent.Executors.newSingleThreadExecutor();
    private boolean batchBusy;
    private Button transferButton;
    private Transfers transfers;
    private final TransferPlan.Selection chosen=new TransferPlan.Selection();
    private int pickerGeneration;
    private String lastReport="아직 연결 진단 기록이 없습니다";
    private final Handler main=new Handler(Looper.getMainLooper());
    private final BroadcastReceiver usbEvents=new BroadcastReceiver() {
        @Override public void onReceive(Context context,Intent intent) {
            UsbDevice device=intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
            if(USB_PERMISSION.equals(intent.getAction())) {
                if(!busy||selected==null||device==null||!selected.getDeviceName().equals(device.getDeviceName())) return;
                if(intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED,false)&&usbManager.hasPermission(device)) permissionReady();
                else {cancelReconnect();idle("USB 접근이 허용되지 않았습니다. 다시 연결할 수 있습니다");}
            } else if(UsbManager.ACTION_USB_DEVICE_DETACHED.equals(intent.getAction())) {
                if(device!=null&&quickStart.matches(device.getDeviceName()))quickStart.cancel();
                if(session!=null&&device!=null&&session.matches(device)) session.stop("USB 케이블 연결이 해제되었습니다");
                else if(selected!=null&&device!=null&&selected.getDeviceName().equals(device.getDeviceName())&&busy) idle("USB 기기가 분리되었습니다");
                if(!busy) scan();
            } else if(!busy){scan();handleAttach(intent);}
        }
    };
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setStatusBarColor(BG); getWindow().setNavigationBarColor(BG);
        usbManager=(UsbManager)getSystemService(USB_SERVICE);
        tabletCapabilities=new TabletCapabilities();
        if(usbManager==null||!getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_USB_HOST))
            compatibilityIssue="이 태블릿은 Android USB 호스트/OTG 기능을 제공하지 않습니다";
        else if(!tabletCapabilities.available())compatibilityIssue="이 태블릿에서 H.264 영상 디코더를 찾지 못했습니다";
        buildUi();
        IntentFilter filter=new IntentFilter(USB_PERMISSION);
        filter.addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED); filter.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        int flags=Build.VERSION.SDK_INT>=33?Context.RECEIVER_NOT_EXPORTED:0;
        registerReceiver(usbEvents,filter,flags);
        scan();
        if(state==null)handleAttach(getIntent());
    }
    @Override protected void onNewIntent(Intent intent){
        super.onNewIntent(intent);
        if(!busy){scan();handleAttach(intent);}
    }
    private void handleAttach(Intent intent){
        if(intent==null||!UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(intent.getAction()))return;
        if(retry.waiting()){main.removeCallbacks(tryReconnect);main.postDelayed(tryReconnect,400);return;}
        UsbDevice device=intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
        if(device==null)return;
        quickStart.attached(device.getDeviceName());
        main.removeCallbacks(startAttached);main.postDelayed(startAttached,500);
    }
    private void tryQuickStart(){
        if(!resumed||busy||retry.waiting()||picker||dialogOpen||compatibilityIssue!=null||
                surface==null||!surface.isValid()||!hasWindowFocus()||viewer.getWidth()==0)return;
        for(int i=0;i<devices.size();i++){
            UsbDevice device=devices.get(i);
            if(!quickStart.matches(device.getDeviceName()))continue;
            if(!usbManager.hasPermission(device))return;
            String key=DeviceProfile.key(device);
            DeviceProfile saved=DeviceProfile.load(this,key);
            if(!quickStart.consume(device.getDeviceName(),key,saved!=null&&saved.quick))return;
            deviceChoice.setSelection(i);profileKey=key;showChoices(saved);selected=device;adjustments=0;
            requestPermission();return;
        }
    }
    private void buildUi() {
        root=new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setBackgroundColor(BG);
        root.setPadding(dp(16),dp(10),dp(16),dp(10)); setContentView(root);
        root.setOnApplyWindowInsetsListener((view,insets)->{
            if(fullScreen){root.setPadding(0,0,0,0);return insets;}
            root.setPadding(dp(16)+insets.getSystemWindowInsetLeft(),dp(10)+insets.getSystemWindowInsetTop(),
                    dp(16)+insets.getSystemWindowInsetRight(),dp(10)+insets.getSystemWindowInsetBottom()); return insets;
        });
        title=text("DeX Tablet",23,INK); title.setTypeface(null,Typeface.BOLD); root.addView(title);
        status=text("갤럭시를 USB 데이터 케이블로 연결하세요",14,MUTED); root.addView(status);
        toolsBar=new LinearLayout(this); toolsBar.setOrientation(LinearLayout.HORIZONTAL);
        HorizontalScrollView toolsScroll=new HorizontalScrollView(this); toolsScroll.setHorizontalScrollBarEnabled(false); toolsScroll.addView(toolsBar); root.addView(toolsScroll);
        toolbarFrame=toolsScroll;toolbarFrame.setVisibility(View.GONE);
        tool("전체 화면",()->setFullScreen(true));
        tool("성능",()->{options.stats=!options.stats;statsChoice.setChecked(options.stats);saveChoices();refreshStats();});
        tool("게임 매핑",this::gameSettings);
        tool("게임 전환 · F9",this::toggleGame);
        tool("마우스 시점 · F8",this::toggleLook);
        tool("뒤로",()->tapKey(KeyEvent.KEYCODE_BACK)); tool("홈",()->tapKey(KeyEvent.KEYCODE_HOME)); tool("최근 앱",()->tapKey(KeyEvent.KEYCODE_APP_SWITCH));
        tool("한/영",()->tapKey(KeyEvent.KEYCODE_LANGUAGE_SWITCH));
        tool("키보드 설정",()->send(new byte[]{15}));
        tool("클립보드",this::clipboardMenu);
        tool("파일 보내기",()->{if(!batchBusy)pickUpload();else toast("파일 전송 중입니다");});
        tool("파일 받기",()->{if(!batchBusy&&!dialogOpen){chosen.clear();browse("/sdcard/Download");}else toast("파일 작업 중입니다");});
        transferButton=button("전송 취소",this::transferAction);
        toolsBar.addView(transferButton);transferButton.setVisibility(View.GONE);
        tool("소리 켜기/끄기",()->{muted=!muted;if(session!=null)session.mute(muted);toast(muted?"태블릿 소리 꺼짐":"태블릿 소리 켜짐");});
        stop=button("연결 종료",this::stopManually); toolsBar.addView(stop);
        setTools(false);
        viewer=new FrameLayout(this); viewer.setBackgroundColor(0xff090e16);
        LinearLayout.LayoutParams vp=new LinearLayout.LayoutParams(-1,0,1); vp.topMargin=dp(10); root.addView(viewer,vp);
        texture=new TextureView(this); texture.setSurfaceTextureListener(this); texture.setFocusable(true); texture.setFocusableInTouchMode(true);
        viewer.addView(texture,new FrameLayout.LayoutParams(-1,-1));
        texture.setOnCapturedPointerListener((v,event)->capturedMouse(event));
        texture.setOnTouchListener((v,event)->touch(event)); texture.setOnGenericMotionListener((v,event)->mouse(event));
        viewer.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            updateTransform();fitSetup();
            if(r-l!=or-ol||b-t!=ob-ot)scheduleResize();
        });
        screenLabel=text("휴대폰의 DeX 화면이 여기에 표시됩니다",17,MUTED); screenLabel.setGravity(Gravity.CENTER);
        viewer.addView(screenLabel,new FrameLayout.LayoutParams(-1,-1)); screenLabel.setClickable(false);
        hud=text("",12,ACCENT);hud.setBackgroundColor(0xc4101722);hud.setPadding(dp(10),dp(6),dp(10),dp(6));
        hud.setVisibility(View.GONE);viewer.addView(hud,new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.START));
        leaveFull=button("축소",()->setFullScreen(false));leaveFull.setVisibility(View.GONE);
        leaveFull.setContentDescription("전체 화면 나가기");leaveFull.setAlpha(.72f);
        viewer.addView(leaveFull,new FrameLayout.LayoutParams(-2,-2,Gravity.END|Gravity.TOP));
        LinearLayout setup=new LinearLayout(this);setup.setOrientation(LinearLayout.VERTICAL);
        setup.setBackground(round(PANEL,18));setup.setPadding(dp(22),dp(12),dp(22),dp(12));
        ScrollView scroll=new ScrollView(this); LinearLayout card=new LinearLayout(this); card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(4),dp(8),dp(4),dp(8));scroll.addView(card);
        setup.addView(scroll,new LinearLayout.LayoutParams(-1,-2,1));
        FrameLayout.LayoutParams cp=new FrameLayout.LayoutParams(dp(540),-2,Gravity.CENTER); cp.setMargins(dp(12),dp(12),dp(12),dp(12)); viewer.addView(setup,cp); setupPanel=setup;
        card.addView(text("갤럭시를 태블릿의 작업 공간으로",22,INK));
        card.addView(text("DeX 지원 갤럭시 → USB → 안드로이드 태블릿\nAndroid 9 이상 · USB 호스트/OTG 필요",14,MUTED));
        card.addView(text("1  연결할 갤럭시",14,ACCENT)); deviceChoice=spinner(new String[]{"연결된 갤럭시 없음"}); card.addView(deviceChoice);
        refresh=button("USB 기기 다시 찾기",this::scan); card.addView(refresh);
        card.addView(text("2  화면 품질",14,ACCENT));
        qualityChoice=spinner(new String[]{"자동 · 60 FPS 우선","고화질 · 긴 변 최대 2560","가볍게 · 최대 1280 / 30 FPS",
                "사용자 지정 · 고급 설정","부드러움 우선 · 최대 90 FPS","사무용 · 최대 60 FPS / 8 Mbps","저지연 게임 · 최대 120 FPS"});
        card.addView(qualityChoice);
        advanced=button("",this::showAdvanced);updateAdvanced();card.addView(advanced);
        card.addView(text("3  DeX 실행 방식",14,ACCENT));
        modeChoice=spinner(new String[]{"가상화면 · 권장", "보조화면 · 호환 모드"}); card.addView(modeChoice);
        audioChoice=new CheckBox(this); audioChoice.setText("갤럭시 소리를 태블릿에서 재생"); audioChoice.setTextColor(INK); audioChoice.setChecked(true); card.addView(audioChoice);
        hidChoice=new CheckBox(this); hidChoice.setText("물리 키보드 전달 · 한글/단축키 권장"); hidChoice.setTextColor(INK); hidChoice.setChecked(true); card.addView(hidChoice);
        lowChoice=checkBox("저지연 모드 · 최신 화면 우선",true);card.addView(lowChoice);
        resizeChoice=checkBox("전체 화면과 회전에 가상화면 크기 맞춤",true);card.addView(resizeChoice);
        adaptiveChoice=checkBox("성능 자동 조절 · 끊김이 지속되면 낮춰 재연결",false);card.addView(adaptiveChoice);
        card.addView(text("자동 조절은 가상화면에서 최대 두 번 해상도와 비트레이트를 낮춥니다. 재연결 시 창 배치가 바뀔 수 있습니다.",13,MUTED));
        statsChoice=checkBox("성능 표시 · FPS, 입력 대기, USB, 디코딩",false);card.addView(statsChoice);
        quickChoice=checkBox("빠른 연결 · 이 갤럭시를 USB로 연결할 때 시작",false);card.addView(quickChoice);
        reconnectChoice=checkBox("같은 갤럭시 자동 재연결 · 앱을 열어 둔 동안",false);card.addView(reconnectChoice);
        reconnectChoice.setOnCheckedChangeListener((v,on)->{if(!on&&!busy&&!restoringChoices)cancelReconnect();});
        deviceChoice.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            public void onItemSelected(AdapterView<?> parent,View item,int index,long id){onDeviceChoice(index);}
            public void onNothingSelected(AdapterView<?> parent){}
        });
        connect=button("유선 DeX 시작",this::requestStart); connect.setTextColor(BG); connect.setBackgroundTintList(android.content.res.ColorStateList.valueOf(ACCENT)); setup.addView(connect);
        Button help=button("연결 방법과 지원 범위",this::help); card.addView(help);
        card.addView(button("연결 진단 복사",()->{String report=session==null?lastReport:session.diagnosticReport();((ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("DeX Tablet diagnostic",report));toast("연결 진단 내용을 복사했습니다");}));
        card.addView(text("갤럭시: USB 디버깅 켜기 → 연결 허용\n태블릿: USB 제어 주체 / OTG 호스트\n카메라·마이크·랜카드의 USB 장치 전달은 지원하지 않습니다.",12,MUTED));
        // Fit setup card on narrow/multi-window displays, too.
        viewer.post(this::fitSetup);
    }
    private void fitSetup(){if(setupPanel==null)return;FrameLayout.LayoutParams p=(FrameLayout.LayoutParams)setupPanel.getLayoutParams();int w=Math.min(dp(540),Math.max(1,viewer.getWidth()-dp(24)));if(p.width!=w){p.width=w;setupPanel.setLayoutParams(p);}}
    private void scan() {
        if(busy) return;
        int oldIndex=deviceChoice.getSelectedItemPosition();
        String oldPath=oldIndex>=0&&oldIndex<devices.size()?devices.get(oldIndex).getDeviceName():null;
        devices.clear();
        if(compatibilityIssue!=null){status.setText(compatibilityIssue);connect.setEnabled(false);return;}
        for(UsbDevice d:usbManager.getDeviceList().values()) if(d.getVendorId()==0x04e8&&UsbTransport.find(d)!=null) devices.add(d);
        devices.sort(Comparator.comparing(UsbDevice::getDeviceName));
        ArrayList<String> labels=new ArrayList<>();
        for(int i=0;i<devices.size();i++) { UsbDevice d=devices.get(i);labels.add((i+1)+". "+(d.getProductName()==null?"Samsung Galaxy":d.getProductName())); }
        if(labels.isEmpty()) labels.add("연결된 갤럭시 없음 · USB 디버깅/케이블 확인");
        ArrayAdapter<String> adapter=new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,labels); deviceChoice.setAdapter(adapter);
        for(int i=0;i<devices.size();i++)if(devices.get(i).getDeviceName().equals(oldPath))deviceChoice.setSelection(i);
        connect.setEnabled(!devices.isEmpty());
        status.setText(devices.isEmpty()?"USB 기기 대기 중 · 태블릿이 USB 제어 주체인지 확인하세요":"갤럭시를 선택하고 유선 DeX 시작을 누르세요");
    }
    private CheckBox checkBox(String name,boolean checked) {
        CheckBox view=new CheckBox(this);view.setText(name);view.setTextColor(INK);view.setChecked(checked);
        return view;
    }
    private EditText number(LinearLayout card,String label,int initial) {
        card.addView(text(label,13,MUTED));
        EditText entry=new EditText(this);
        entry.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        entry.setSingleLine(true);entry.setText(Integer.toString(initial));entry.setSelectAllOnFocus(true);
        card.addView(entry);return entry;
    }
    private int value(EditText view){
        try{return Integer.parseInt(view.getText().toString().trim());}
        catch(NumberFormatException error){throw new IllegalArgumentException("모든 항목에 숫자를 입력하세요");}
    }
    private void showAdvanced(){
        LinearLayout card=new LinearLayout(this);card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(22),dp(10),dp(22),dp(8));
        ScrollView scroll=new ScrollView(this);scroll.addView(card);
        card.addView(text("가로·세로는 짝수로 입력하세요. 실제 FPS는 갤럭시 화면과 디코더, 앱에 따라 달라집니다.",14,MUTED));
        EditText w=number(card,"가로 px · 240~4096",options.width);
        EditText h=number(card,"세로 px · 240~4096",options.height);
        EditText dpi=number(card,"DPI · 100~640",options.dpi);
        card.addView(text("최대 FPS",13,MUTED));
        Spinner rate=spinner(new String[]{"30 FPS","60 FPS","90 FPS","120 FPS"});
        for(int i=0;i<DeviceProfile.RATES.length;i++)if(DeviceProfile.RATES[i]==options.fps)rate.setSelection(i);
        card.addView(rate);
        EditText bitrate=number(card,"비트레이트 · 1~100 Mbps",options.mbps);
        CheckBox fit=checkBox("사용자 지정도 화면 비율에 맞춤 · 긴 변을 상한으로 사용",options.customResize);
        card.addView(fit);
        TextView error=text("",14,0xffffad9c);card.addView(error);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("고급 화면 설정").setView(scroll)
                .setNegativeButton("취소",null).setPositiveButton("직접 설정 적용",null).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            try{
                DisplayProfile d=DisplayProfile.custom(value(w),value(h),value(dpi),
                        DeviceProfile.RATES[rate.getSelectedItemPosition()],value(bitrate),tabletCapabilities);
                options.width=d.width;options.height=d.height;options.dpi=d.dpi;options.fps=d.fps;
                options.mbps=d.bitRate/1000000;options.customResize=fit.isChecked();
                if(options.customResize)resizeChoice.setChecked(true);
                qualityChoice.setSelection(DisplayProfile.CUSTOM);updateAdvanced();dialog.dismiss();
            }catch(IllegalArgumentException e){error.setText(e.getMessage());scroll.post(()->scroll.fullScroll(View.FOCUS_DOWN));}
        });
    }
    private void updateAdvanced(){
        advanced.setText(String.format(Locale.ROOT,"고급 설정  ·  %d × %d  /  %d DPI  /  %d FPS  /  %d Mbps",
                options.width,options.height,options.dpi,options.fps,options.mbps));
    }
    private void readChoices(){
        options.quality=qualityChoice.getSelectedItemPosition();options.mode=modeChoice.getSelectedItemPosition();
        options.audio=audioChoice.isChecked();options.hid=hidChoice.isChecked();options.lowLatency=lowChoice.isChecked();
        options.stats=statsChoice.isChecked();options.reconnect=reconnectChoice.isChecked();
        options.quick=quickChoice.isChecked();options.adaptive=adaptiveChoice.isChecked();options.resize=resizeChoice.isChecked();
    }
    private void showChoices(DeviceProfile next){
        restoringChoices=true;
        options=next;qualityChoice.setSelection(next.quality);modeChoice.setSelection(next.mode);
        audioChoice.setChecked(next.audio);hidChoice.setChecked(next.hid);lowChoice.setChecked(next.lowLatency);
        statsChoice.setChecked(next.stats);reconnectChoice.setChecked(next.reconnect);updateAdvanced();
        quickChoice.setChecked(next.quick);adaptiveChoice.setChecked(next.adaptive);resizeChoice.setChecked(next.resize);
        restoringChoices=false;
    }
    private void saveChoices(){if(sessionDisplayed)options.save(this,profileKey);}
    private void onDeviceChoice(int index){
        if(busy||retry.waiting()||index<0||index>=devices.size())return;
        UsbDevice phone=devices.get(index);
        String key=usbManager.hasPermission(phone)?DeviceProfile.key(phone):null;
        if(key!=null&&key.equals(profileKey))return;
        if(profileKey!=null||key!=null){
            DeviceProfile saved=DeviceProfile.load(this,key);
            showChoices(saved==null?new DeviceProfile():saved);
        }
        profileKey=key;
    }
    private void cancelReconnect(){
        retry.cancel();autoAttempt=false;main.removeCallbacks(tryReconnect);quickStart.cancel();main.removeCallbacks(startAttached);
        reduced=null;restoreFull=false;restoreMute=false;
    }
    private void reconnect(){
        if(!retry.waiting()||!resumed||busy||picker||isFinishing()||isDestroyed())return;
        if(surface==null||!surface.isValid()||viewer.getWidth()==0||viewer.getHeight()==0)return;
        if(!hasWindowFocus()){main.postDelayed(tryReconnect,1000);return;}
        scan();
        UsbDevice found=null;
        for(UsbDevice phone:devices){
            if(usbManager.hasPermission(phone)&&retry.matches(DeviceProfile.key(phone))){found=phone;break;}
        }
        if(found==null&&devices.size()==1&&!usbManager.hasPermission(devices.get(0)))found=devices.get(0);
        if(found==null){
            status.setText("재연결 대기 중 · 이전 갤럭시를 연결하세요");
            main.postDelayed(tryReconnect,2000);
            return;
        }
        if(!retry.beginAttempt()){cancelReconnect();status.setText("자동 재연결 중단 · 수동으로 다시 시작하세요");return;}
        selected=found;autoAttempt=true;requestPermission();
    }
    private void requestStart() {
        if(busy||devices.isEmpty()||compatibilityIssue!=null)return;
        int index=deviceChoice.getSelectedItemPosition();if(index<0||index>=devices.size())return;
        if(retry.waiting()&&(!usbManager.hasPermission(devices.get(index))||!retry.matches(DeviceProfile.key(devices.get(index))))){
            cancelReconnect();onDeviceChoice(index);
        }
        cancelReconnect();adjustments=0;readChoices();selected=devices.get(index);
        requestPermission();
    }
    private void permissionReady(){
        if(!busy||session!=null||selected==null)return;
        String key=DeviceProfile.key(selected);
        if(autoAttempt&&!retry.matches(key)){
            cancelReconnect();profileKey=null;showChoices(new DeviceProfile());
            idle("다른 갤럭시입니다. 직접 선택하여 연결하세요");return;
        }
        boolean fresh=key!=null&&!key.equals(profileKey);
        profileKey=key;
        DeviceProfile saved=DeviceProfile.load(this,key);
        if(autoAttempt){
            if(saved==null||!saved.reconnect){cancelReconnect();idle("다시 연결할 설정이 없습니다");return;}
            showChoices(saved);
        } else if(fresh&&saved!=null){
            activeDialog=new AlertDialog.Builder(this).setTitle("저장한 기기 설정")
                .setMessage("이 갤럭시에서 마지막으로 사용한 설정을 불러올까요?")
                .setPositiveButton("불러오기",(d,w)->{if(busy){showChoices(saved);configureSession();}})
                .setNegativeButton("현재 설정 사용",(d,w)->{if(busy){
                    options.games=saved.games;options.game=saved.game;configureSession();
                }})
                .setOnCancelListener(d->idle("연결 취소")).show();
            return;
        } else if(fresh){
            options.games=new GameProfiles();options.game=false;
        }
        configureSession();
    }
    private void configureSession(){
        if(!busy||selected==null||session!=null)return;
        try{pendingConfig=options.config(viewer.getWidth(),viewer.getHeight(),tabletCapabilities);}
        catch(IllegalArgumentException e){cancelReconnect();idle(e.getMessage());return;}
        if(pendingConfig.overlay)activeDialog=new AlertDialog.Builder(this).setTitle("보조화면 호환 모드")
            .setMessage("갤럭시에 작은 보조화면이 나타납니다. 종료 시 이전 설정으로 복원하며, 강제 분리 시 같은 기기의 다음 연결에서 다시 시도합니다. 일부 One UI에서 창 이동 중 SystemUI가 재시작될 수 있습니다.")
            .setPositiveButton("연결",(d,w)->openSession()).setNegativeButton("취소",(d,w)->{cancelReconnect();idle("연결 취소");})
            .setOnCancelListener(d->{cancelReconnect();idle("연결 취소");}).show();
        else openSession();
    }
    private void requestPermission() {
        busy=true; connect.setEnabled(false); refresh.setEnabled(false);
        status.setText("태블릿의 USB 접근 허용을 확인하세요");
        if(usbManager.hasPermission(selected)) { permissionReady();return; }
        Intent intent=new Intent(USB_PERMISSION).setPackage(getPackageName());
        PendingIntent pi=PendingIntent.getBroadcast(this,0,intent,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_MUTABLE);
        try{usbManager.requestPermission(selected,pi);}catch(RuntimeException e){cancelReconnect();idle("USB 허용 요청 실패: "+e.getMessage());}
    }
    private void openSession() {
        if(!busy||session!=null||selected==null||pendingConfig==null)return;
        activeDialog=null;
        if(surface==null||!surface.isValid()) { idle("화면 준비가 완료되지 않았습니다. 다시 시작하세요");return; }
        sessionDisplayed=false;toolbarFrame.setVisibility(View.VISIBLE);
        setupPanel.setVisibility(View.GONE); screenLabel.setVisibility(View.VISIBLE); screenLabel.setText("DeX 화면 준비 중…");
        usingHid=pendingConfig.hid; muted=false; keyboard.release();sdkKeys.clear();stop.setEnabled(true);
        lastResizeW=lastResizeH=0;pressure.reset();
        final int active=++generation;
        DexSession created=new DexSession(this,selected,pendingConfig,surface,new DexSession.Listener() {
            private void update(Runnable r){ui(()->{if(active==generation)r.run();});}
            public void status(String message){update(()->status.setText(message));}
            public void ready(){update(()->{
                if(session==null||!session.isReady())return;
                status.setText("첫 화면 수신 대기 중");
                main.postDelayed(()->{
                    if(active==generation&&session!=null&&!sessionDisplayed&&session.isReady())
                        session.stop("첫 화면을 받지 못했습니다. 해상도나 최대 FPS를 낮춰 다시 연결하세요");
                },20000);
            });}
            public void size(int width,int height){update(()->{
                releaseInputs();remoteWidth=width;remoteHeight=height;updateTransform();
                pressure.reset();adaptAfter=SystemClock.elapsedRealtime()+8000;
                if(sessionDisplayed&&!batchBusy)connectedStatus();
            });}
            public void firstFrame(){update(()->{
                if(session==null||!session.isReady()||sessionDisplayed)return;
                screenLabel.setVisibility(View.GONE);sessionDisplayed=true;
                forwardInput=true;setTools(true);texture.requestFocus();saveChoices();
                retry.displayed(profileKey,options.reconnect);autoAttempt=false;
                main.postDelayed(()->{
                    if(generation==active&&session!=null&&session.isReady()&&sessionDisplayed)retry.stable(profileKey);
                },30000);
                if(restoreFull&&!fullScreen)setFullScreen(true);
                if(restoreMute){muted=true;session.mute(true);}
                restoreFull=restoreMute=false;
                adaptAfter=SystemClock.elapsedRealtime()+8000;
                refreshStats();requestRate(pendingConfig.fps);scheduleResize();connectedStatus();
                if(profileKey==null)toast("기기 식별이 불가능해 자동 연결과 기기별 설정 저장을 사용할 수 없습니다");
            });}
            public void clipboard(String text){update(()->receiveClipboard(text));}
            public void resetInput(){update(()->{clearInputs();toast("입력이 밀려 눌린 키를 해제했습니다");});}
            public void warning(String message){update(()->{status.setText(message);toast(message);});}
            public void failed(Exception error){update(()->status.setText("연결 오류: "+error.getMessage()));}
            public void stopped(String message){update(()->{
                if(session!=null)lastReport=session.diagnosticReport();
                if(reduced!=null&&restartReduced())return;
                session=null;idle(message);
                if(retry.waiting()&&resumed)main.postDelayed(tryReconnect,retry.delayMs());
            });}
        });
        session=created;created.start();
    }
    private void idle(String message) {
        reduced=null;restoreFull=restoreMute=false;main.removeCallbacks(fitDisplay);pressure.reset();
        generation++;busy=false;forwardInput=false;selected=null;pendingConfig=null;clearInputs();
        if(subDialog!=null){subDialog.dismiss();subDialog=null;}
        if(activeDialog!=null){activeDialog.dismiss();activeDialog=null;}
        dialogOpen=false;sessionDisplayed=false;batchBusy=false;clipboardUntil=0;
        if(transfers!=null)transfers.plan.cancel();
        transfers=null;transferButton.setVisibility(View.GONE);chosen.clear();downloadPaths.clear();
        if(fullScreen)setFullScreen(false);
        requestRate(0);refreshStats();toolbarFrame.setVisibility(View.GONE);
        setTools(false);setupPanel.setVisibility(View.VISIBLE);screenLabel.setVisibility(View.GONE);
        refresh.setEnabled(true);scan();status.setText(message);
    }
    private void setTools(boolean enabled) { for(int i=0;i<toolsBar.getChildCount();i++)toolsBar.getChildAt(i).setEnabled(enabled); }
    private void send(byte[] data){if(session!=null)session.send(data);}
    private void tapKey(int key){send(ScrcpyWire.key(0,key,0,0));send(ScrcpyWire.key(1,key,0,0));texture.requestFocus();}
    private void requestRate(int fps){
        WindowManager.LayoutParams params=getWindow().getAttributes();
        params.preferredRefreshRate=fps>=90?fps:0;
        getWindow().setAttributes(params);
    }
    private void refreshStats(){main.removeCallbacks(updateStats);updateStats.run();}
    private void connectedStatus(){
        status.setText(String.format(Locale.ROOT,"USB 연결됨 · %d × %d · 최대 %d FPS%s%s",remoteWidth,remoteHeight,pendingConfig.fps,
                adjustments>0?" · 자동 조절 "+adjustments+"단계":"",options.game?" · 게임 "+options.games.name():""));
    }
    private void scheduleResize(){
        main.removeCallbacks(fitDisplay);
        if(sessionDisplayed&&pendingConfig!=null&&pendingConfig.flex)main.postDelayed(fitDisplay,350);
    }
    private void resizeDesktop(){
        if(!resumed||picker||session==null||!session.isReady()||!sessionDisplayed||!pendingConfig.flex)return;
        int[] size=DisplayProfile.fit(viewer.getWidth(),viewer.getHeight(),pendingConfig.edgeLimit,
                pendingConfig.fps,pendingConfig.decoder,tabletCapabilities);
        if(size==null||(size[0]==lastResizeW&&size[1]==lastResizeH))return;
        lastResizeW=size[0];lastResizeH=size[1];
        if(size[0]==remoteWidth&&size[1]==remoteHeight)return;
        releaseInputs();send(ScrcpyWire.resize(size[0],size[1]));
    }
    private void checkQuality(){
        long now=SystemClock.elapsedRealtime();
        if(now<adaptAfter||adjustments>=2||!resumed||!hasWindowFocus()||picker||dialogOpen||transfers!=null||
                bindKey!=0||profileKey==null||pendingConfig.overlay||reduced!=null){
            pressure.reset();return;
        }
        if(!session.overloaded(pressure,now))return;
        int edge=AdaptiveQuality.nextEdge(Math.max(remoteWidth,remoteHeight));
        int rate=AdaptiveQuality.lowerRate(pendingConfig.bitRate);
        int[] target=DisplayProfile.fit(remoteWidth,remoteHeight,edge,pendingConfig.fps,pendingConfig.decoder,tabletCapabilities);
        if(target==null||rate==pendingConfig.bitRate&&target[0]==remoteWidth&&target[1]==remoteHeight)return;
        // Build a fresh config. Saved choices must survive a temporary reduction.
        DexSession.Config c=new DexSession.Config();
        c.width=target[0];c.height=target[1];c.edgeLimit=Math.max(c.width,c.height);
        c.dpi=Math.max(100,pendingConfig.dpi*c.edgeLimit/Math.max(remoteWidth,remoteHeight));
        c.fps=pendingConfig.fps;c.bitRate=rate;c.decoder=pendingConfig.decoder;c.flex=pendingConfig.flex;
        c.lowLatency=pendingConfig.lowLatency;c.hid=pendingConfig.hid;c.audio=pendingConfig.audio;
        reduced=c;restoreFull=fullScreen;restoreMute=muted;
        releaseInputs();forwardInput=false;setTools(false);stop.setEnabled(true);
        toast(String.format(Locale.KOREA,"지속적인 지연 감지 · %d × %d / %.1f Mbps로 다시 연결합니다",c.width,c.height,rate/1e6));
        session.stop("성능 자동 조절 중");
    }
    private boolean restartReduced(){
        if(selected==null||!resumed||!usbManager.hasPermission(selected)||!profileKey.equals(DeviceProfile.key(selected))
                ||surface==null||!surface.isValid())return false;
        UsbDevice actual=usbManager.getDeviceList().get(selected.getDeviceName());
        if(actual==null||!profileKey.equals(DeviceProfile.key(actual)))return false;
        selected=actual;session=null;pendingConfig=reduced;reduced=null;adjustments++;
        sessionDisplayed=false;clearInputs();refreshStats();openSession();
        if(fullScreen)toolbarFrame.setVisibility(View.GONE);
        return true;
    }
    private void stopManually(){
        cancelReconnect();releaseInputs();
        if(session!=null)session.stop("사용자가 연결을 종료했습니다");
    }
    private void setFullScreen(boolean enabled){
        fullScreen=enabled;
        int show=enabled?View.GONE:View.VISIBLE;
        title.setVisibility(show);status.setVisibility(show);toolbarFrame.setVisibility(show);
        leaveFull.setVisibility(enabled?View.VISIBLE:View.GONE);
        LinearLayout.LayoutParams lp=(LinearLayout.LayoutParams)viewer.getLayoutParams();
        lp.topMargin=enabled?0:dp(10);viewer.setLayoutParams(lp);
        if(enabled)root.setPadding(0,0,0,0);
        if(Build.VERSION.SDK_INT>=30){
            WindowInsetsController controller=getWindow().getInsetsController();
            if(controller!=null){
                controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                if(enabled)controller.hide(WindowInsets.Type.systemBars());else controller.show(WindowInsets.Type.systemBars());
            }
        }else getWindow().getDecorView().setSystemUiVisibility(enabled?
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY:0);
        root.requestApplyInsets();texture.requestFocus();
    }
    private void clearInputs(){
        touches.clear();pad.release();main.removeCallbacks(endSwipe);mouseButtons=0;
        if(texture.hasPointerCapture())texture.releasePointerCapture();
        bindKey=0;ignoreBindingClick=false;keyboard.release();sdkKeys.clear();forwardedKeys.clear();
    }
    private String bindingName(int code){
        if(code==BUTTON_CODE+1)return "마우스 왼쪽";
        if(code==BUTTON_CODE+2)return "마우스 오른쪽";
        if(code==BUTTON_CODE+4)return "마우스 가운데";
        return KeyEvent.keyCodeToString(code).replace("KEYCODE_","");
    }
    private static final int STICK_CENTER=-1,LOOK_CENTER=-2;
    private GameProfiles.Profile gameProfile(){return options.games.current();}
    private void toggleGame(){
        if(!sessionDisplayed||session==null||!session.isReady())return;
        releaseInputs();bindKey=0;options.game=!options.game;saveChoices();connectedStatus();
        toast(options.game?"게임 매핑 켜짐 · "+options.games.name():"게임 매핑 꺼짐 · 일반 키보드");
        texture.requestFocus();
    }
    private void toggleLook(){
        if(!sessionDisplayed||session==null||!session.isReady())return;
        if(texture.hasPointerCapture()){releaseInputs();toast("마우스 시점 꺼짐");return;}
        if(!options.game||!gameProfile().look){toast("게임 매핑에서 게임 모드와 마우스 시점을 먼저 켜세요");return;}
        releaseInputs();bindKey=0;texture.requestFocus();texture.requestPointerCapture();
        texture.postDelayed(()->{
            if(sessionDisplayed&&options.game&&gameProfile().look&&!texture.hasPointerCapture()&&hasWindowFocus())
                toast("마우스 캡처가 승인되지 않았습니다. 마우스를 연결하고 F8을 다시 누르세요");
        },600);
    }
    @Override public void onPointerCaptureChanged(boolean captured){
        super.onPointerCaptureChanged(captured);
        if(!captured){
            main.removeCallbacks(endSwipe);pad.stopLook();mouseEdges(0);
        }else if(!sessionDisplayed||!options.game||!gameProfile().look||dialogOpen||picker){
            texture.releasePointerCapture();
        }else toast("마우스 시점 켜짐 · F8 또는 Esc로 해제");
    }
    private boolean capturedMouse(MotionEvent e){
        if(!forwardInput||session==null||!session.isReady()||!options.game||!gameProfile().look||dialogOpen||picker)return false;
        int action=e.getActionMasked();
        if(action==MotionEvent.ACTION_CANCEL){releaseInputs();return true;}
        lastX=GameProfiles.pixel(gameProfile().lookX,remoteWidth);lastY=GameProfiles.pixel(gameProfile().lookY,remoteHeight);
        mouseEdges(e.getButtonState());
        if(action==MotionEvent.ACTION_SCROLL){
            send(ScrcpyWire.scroll(lastX,lastY,remoteWidth,remoteHeight,e.getAxisValue(MotionEvent.AXIS_HSCROLL),
                    e.getAxisValue(MotionEvent.AXIS_VSCROLL),nativeMouseButtons()));
        }else if(action==MotionEvent.ACTION_MOVE||action==MotionEvent.ACTION_HOVER_MOVE){
            boolean padSource=e.isFromSource(InputDevice.SOURCE_TOUCHPAD);
            float dx=padSource?e.getAxisValue(MotionEvent.AXIS_RELATIVE_X):e.getX();
            float dy=padSource?e.getAxisValue(MotionEvent.AXIS_RELATIVE_Y):e.getY();
            pad.look(dx,dy,gameProfile(),remoteWidth,remoteHeight);
            main.removeCallbacks(endSwipe);main.postDelayed(endSwipe,120);
        }
        return true;
    }
    private void profileDialog(boolean create){
        EditText name=new EditText(this);name.setSingleLine(true);name.setHint("게임 이름");
        if(!create){name.setText(options.games.name());name.selectAll();}
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(create?"게임 프로필 추가":"이름 변경")
                .setView(name).setPositiveButton("저장",null).setNegativeButton("취소",null).create();
        subDialog=dialog;dialog.setOnDismissListener(d->{if(subDialog==dialog)subDialog=null;});
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            try{
                if(create)options.games.create(name.getText().toString());
                else options.games.rename(name.getText().toString());
                dialog.dismiss();reopenGameSettings();
            }catch(IllegalArgumentException e){name.setError(e.getMessage());}
        });
    }
    private void reopenGameSettings(){
        if(activeDialog!=null){activeDialog.setOnDismissListener(null);activeDialog.dismiss();activeDialog=null;}
        saveChoices();gameSettings();
    }
    private void gameSettings(){
        if(session==null||!session.isReady())return;
        releaseInputs();bindKey=0;dialogOpen=true;
        GameProfiles.Profile p=gameProfile();
        LinearLayout card=new LinearLayout(this);card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(20),dp(8),dp(20),dp(8));ScrollView scroll=new ScrollView(this);scroll.addView(card);
        Spinner profile=spinner(options.games.names());profile.setSelection(options.games.index());card.addView(profile);
        profile.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            public void onItemSelected(AdapterView<?> parent,View item,int index,long id){
                if(p!=gameProfile()||!profile.isAttachedToWindow()||index==options.games.index())return;
                options.games.select(index);reopenGameSettings();
            }
            public void onNothingSelected(AdapterView<?> parent){}
        });
        LinearLayout actions=new LinearLayout(this);card.addView(actions);
        actions.addView(button("추가",()->profileDialog(true)),new LinearLayout.LayoutParams(0,-2,1));
        actions.addView(button("이름 변경",()->profileDialog(false)),new LinearLayout.LayoutParams(0,-2,1));
        Button remove=button("삭제",()->{
            subDialog=new AlertDialog.Builder(this).setMessage("‘"+options.games.name()+"’ 프로필과 키 지정을 삭제할까요?")
                .setNegativeButton("취소",null).setPositiveButton("삭제",(d,w)->{
                    options.games.deleteCurrent();reopenGameSettings();
                }).show();
        });
        remove.setEnabled(options.games.names().length>1);actions.addView(remove,new LinearLayout.LayoutParams(0,-2,1));
        CheckBox game=checkBox("게임 매핑 사용 · F9로 전환",options.game);card.addView(game);
        game.setOnCheckedChangeListener((v,on)->options.game=on);
        CheckBox mouse=checkBox("왼쪽 클릭과 드래그를 터치로 전송",p.mouseTouch);card.addView(mouse);
        mouse.setOnCheckedChangeListener((v,on)->p.mouseTouch=on);
        CheckBox stick=checkBox("WASD 가상 조이스틱",p.stick);card.addView(stick);
        stick.setOnCheckedChangeListener((v,on)->{p.stick=on;if(on)game.setChecked(true);});
        card.addView(button("이동 중심 지정  ·  "+percent(p.anchorX,p.anchorY),()->{
            stick.setChecked(true);beginBinding(STICK_CENTER,"가상 조이스틱 중심");
        }));
        slider(card,"조이스틱 반경",p.radius,2,30,1,n->p.radius=n);
        CheckBox look=checkBox("마우스 시점 사용 · F8로 잠금 / Esc로 해제",p.look);card.addView(look);
        look.setOnCheckedChangeListener((v,on)->{p.look=on;if(on)game.setChecked(true);});
        card.addView(button("시점 중심 지정  ·  "+percent(p.lookX,p.lookY),()->{
            look.setChecked(true);beginBinding(LOOK_CENTER,"마우스 시점 중심");
        }));
        slider(card,"마우스 감도",p.sensitivity,10,400,5,n->p.sensitivity=n);
        card.addView(text("움직임을 제어할 게임 화면의 중심을 지정하세요. WASD 이동을 켜면 해당 키의 고정 터치보다 먼저 적용됩니다.",14,MUTED));
        Button capture=button("키 지정 시작",()->{});card.addView(capture);
        final boolean[] listening={false};
        capture.setOnClickListener(v->{listening[0]=true;capture.setText("연결할 키를 누르세요 · Esc 취소");});
        LinearLayout mouseRow=new LinearLayout(this);card.addView(mouseRow);
        for(int button:new int[]{1,2,4}){
            int code=BUTTON_CODE+button;
            mouseRow.addView(button(bindingName(code),()->beginBinding(code,bindingName(code))),new LinearLayout.LayoutParams(0,-2,1));
        }
        card.addView(text("고정 위치를 지정하면 누르고 있는 동안 그 자리가 눌립니다. 같은 키를 지정하면 위치를 바꿀 수 있습니다.",14,MUTED));
        LinearLayout entries=new LinearLayout(this);entries.setOrientation(LinearLayout.VERTICAL);card.addView(entries);
        for(Map.Entry<Integer,int[]> entry:p.mapping.entrySet()){
            int key=entry.getKey();int[] point=entry.getValue();
            Button row=button(bindingName(key)+"  ·  "+percent(point[0],point[1])+"  ·  삭제",()->{});
            row.setOnClickListener(v->{p.mapping.remove(key);entries.removeView(row);saveChoices();});
            entries.addView(row);
        }
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("게임 프로필과 조작").setView(scroll)
                .setPositiveButton("완료",null).create();
        activeDialog=dialog;
        dialog.setOnDismissListener(d->{
            if(activeDialog!=dialog)return;
            dialogOpen=false;activeDialog=null;saveChoices();texture.requestFocus();
            if(bindKey==0&&sessionDisplayed)connectedStatus();
        });
        dialog.setOnKeyListener((d,key,event)->{
            if(!listening[0]||event.getAction()!=KeyEvent.ACTION_DOWN)return false;
            if(key==KeyEvent.KEYCODE_ESCAPE||key==KeyEvent.KEYCODE_BACK){
                listening[0]=false;capture.setText("키 지정 시작");return true;
            }
            if(key==KeyEvent.KEYCODE_F8||key==KeyEvent.KEYCODE_F9){toast("F8과 F9는 게임 전환용으로 예약돼 있습니다");return true;}
            if(p.stick&&GamePad.movementKey(key)){toast("WASD 고정 위치를 지정하려면 조이스틱을 먼저 꺼 주세요");return true;}
            if(key<=0||key==KeyEvent.KEYCODE_POWER||key==KeyEvent.KEYCODE_VOLUME_UP||key==KeyEvent.KEYCODE_VOLUME_DOWN
                    ||KeyEvent.isModifierKey(key)||event.getRepeatCount()>0)return true;
            beginBinding(key,bindingName(key));return true;
        });
        dialog.show();
    }
    private String percent(int x,int y){return String.format(Locale.ROOT,"%.2f%%, %.2f%%",x/100d,y/100d);}
    private void slider(LinearLayout card,String name,int value,int min,int max,int step,java.util.function.IntConsumer save){
        TextView label=text(name+"  "+value+"%",14,INK);card.addView(label);
        SeekBar slider=new SeekBar(this);slider.setContentDescription(name);slider.setMax((max-min)/step);slider.setProgress((value-min)/step);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar bar,int progress,boolean user){
                int n=min+progress*step;label.setText(String.format(Locale.ROOT,"%s  %d%%",name,n));save.accept(n);
            }
            public void onStartTrackingTouch(SeekBar bar){}
            public void onStopTrackingTouch(SeekBar bar){}
        });
        card.addView(slider);
    }
    private void beginBinding(int code,String label){
        options.game=true;bindKey=code;
        if(activeDialog!=null)activeDialog.dismiss();
        status.setText(label+" · 게임 화면에서 위치를 누르세요");
        toast(label+" · 화면을 누르면 저장됩니다. 뒤로 가면 취소됩니다");
    }
    private void recordBinding(int[] point){
        int x=GameProfiles.unit(point[0],remoteWidth),y=GameProfiles.unit(point[1],remoteHeight);
        GameProfiles.Profile p=gameProfile();
        if(bindKey==STICK_CENTER){p.anchorX=x;p.anchorY=y;}
        else if(bindKey==LOOK_CENTER){p.lookX=x;p.lookY=y;}
        else p.mapping.put(bindKey,new int[]{x,y});
        bindKey=0;saveChoices();status.setText("터치 위치 저장 완료 · "+percent(x,y));
    }
    private boolean mappedButton(int code,boolean down){
        int[] location=gameProfile().mapping.get(code);
        if(!options.game||location==null)return false;
        long id=TouchState.KEY_BASE+code;
        if(!down)touches.up(id);
        else touches.down(id,GameProfiles.pixel(location[0],remoteWidth),
                GameProfiles.pixel(location[1],remoteHeight),remoteWidth,remoteHeight);
        return true;
    }
    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int code=event.getKeyCode();
        if(forwardInput&&!dialogOpen&&!picker&&session!=null&&session.isReady()&&event.getDeviceId()!=-1) {
            if(code==KeyEvent.KEYCODE_VOLUME_UP||code==KeyEvent.KEYCODE_VOLUME_DOWN||code==KeyEvent.KEYCODE_POWER) return super.dispatchKeyEvent(event);
            // Local escape hatch. Release all remote keys before opening the exit dialog.
            if(code==KeyEvent.KEYCODE_ESCAPE&&event.isCtrlPressed()&&event.isAltPressed()) {
                if(event.getAction()==KeyEvent.ACTION_DOWN&&event.getRepeatCount()==0) exitDialog();return true;
            }
            if(event.getAction()==KeyEvent.ACTION_DOWN||event.getAction()==KeyEvent.ACTION_UP) {
                boolean down=event.getAction()==KeyEvent.ACTION_DOWN;
                if(bindKey!=0&&down&&(code==KeyEvent.KEYCODE_ESCAPE||code==KeyEvent.KEYCODE_BACK)){
                    bindKey=0;connectedStatus();toast("위치 지정 취소");return true;
                }
                if(code==KeyEvent.KEYCODE_F9||code==KeyEvent.KEYCODE_F8){
                    if(event.getAction()==KeyEvent.ACTION_DOWN&&event.getRepeatCount()==0){
                        if(code==KeyEvent.KEYCODE_F9)toggleGame();else toggleLook();
                    }
                    return true;
                }
                if(code==KeyEvent.KEYCODE_ESCAPE&&texture.hasPointerCapture()){
                    if(event.getAction()==KeyEvent.ACTION_DOWN)releaseInputs();
                    return true;
                }
                if(bindKey==code)return true;
                // After a mode change, ignore repeats and key-up from the previous mode.
                if(!down){if(!forwardedKeys.remove(code))return true;}
                else if(event.getRepeatCount()==0)forwardedKeys.add(code);
                else if(!forwardedKeys.contains(code))return true;
                if(options.game&&pad.key(code,event.getAction()==KeyEvent.ACTION_DOWN,gameProfile(),remoteWidth,remoteHeight))return true;
                if(mappedButton(code,event.getAction()==KeyEvent.ACTION_DOWN))return true;
                if(usingHid) {
                    byte[] report=keyboard.event(code,event.getAction()==KeyEvent.ACTION_DOWN);
                    if(report!=null) {if(event.getRepeatCount()==0)send(ScrcpyWire.keyboardReport(report));return true;}
                }
                if(event.getAction()==KeyEvent.ACTION_DOWN)sdkKeys.add(code);else sdkKeys.remove(code);
                send(ScrcpyWire.key(event.getAction(),code,event.getRepeatCount(),event.getMetaState()));return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }
    private void releaseInputs() {
        forwardedKeys.clear();
        byte[] released=keyboard.release();if(usingHid)send(ScrcpyWire.keyboardReport(released));
        for(int key:sdkKeys)send(ScrcpyWire.key(KeyEvent.ACTION_UP,key,0,0));sdkKeys.clear();
        main.removeCallbacks(endSwipe);mouseEdges(0);pad.release();touches.release();
        if(texture!=null&&texture.hasPointerCapture())texture.releasePointerCapture();
    }
    @Override public void onWindowFocusChanged(boolean focused){
        super.onWindowFocusChanged(focused);
        if(!focused)releaseInputs();
        else if(!busy){main.removeCallbacks(startAttached);main.postDelayed(startAttached,350);}
    }
    private Viewport viewport(){return new Viewport(viewer.getWidth(),viewer.getHeight(),remoteWidth,remoteHeight);}
    private void updateTransform() {
        if(texture==null||texture.getWidth()==0||texture.getHeight()==0)return;
        Viewport fit=viewport();Matrix transform=new Matrix();
        transform.setScale(fit.width/texture.getWidth(),fit.height/texture.getHeight());transform.postTranslate(fit.left,fit.top);texture.setTransform(transform);
    }
    private boolean touch(MotionEvent e) {
        if(!forwardInput||session==null||!session.isReady()||dialogOpen||picker)return false;
        texture.requestFocus();
        if(e.isFromSource(InputDevice.SOURCE_MOUSE))return pointer(e);
        int action=e.getActionMasked();
        if(action==MotionEvent.ACTION_CANCEL){touches.cancelFingers();return true;}
        Viewport fit=viewport();
        int index=e.getActionIndex();
        if(action==MotionEvent.ACTION_DOWN||action==MotionEvent.ACTION_POINTER_DOWN){
            int[] point=fit.map(e.getX(index),e.getY(index),false);
            if(point!=null){
                if(bindKey!=0)recordBinding(point);
                else touches.down(e.getPointerId(index),point[0],point[1],remoteWidth,remoteHeight);
            }
        }else if(action==MotionEvent.ACTION_MOVE){
            for(int i=0;i<e.getPointerCount();i++){
                int id=e.getPointerId(i);
                if(!touches.held(id))continue;
                int[] point=fit.map(e.getX(i),e.getY(i),true);
                if(point!=null)touches.move(id,point[0],point[1]);
            }
        }else if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_POINTER_UP){
            int id=e.getPointerId(index);
            int[] point=fit.map(e.getX(index),e.getY(index),true);
            if(point!=null)touches.move(id,point[0],point[1]);
            touches.up(id);
        }
        return true;
    }
    private boolean mouse(MotionEvent e){
        return forwardInput&&!dialogOpen&&!picker&&session!=null&&session.isReady()&&pointer(e);
    }
    private int nativeMouseButtons(){
        int state=mouseButtons;
        if(options.game){
            for(int button:new int[]{1,2,4})if(gameProfile().mapping.containsKey(BUTTON_CODE+button))state&=~button;
            if(gameProfile().mouseTouch)state&=~MotionEvent.BUTTON_PRIMARY;
        }
        return state;
    }
    private void mouseEdges(int buttons){
        int changes=mouseButtons^buttons;
        while(changes!=0){
            int button=Integer.lowestOneBit(changes);changes&=~button;
            boolean down=(buttons&button)!=0;
            mouseButtons^=button;
            if(mappedButton(BUTTON_CODE+button,down))continue;
            if(options.game&&gameProfile().mouseTouch&&button==MotionEvent.BUTTON_PRIMARY){
                if(down)touches.down(TouchState.MOUSE,lastX,lastY,remoteWidth,remoteHeight);
                else touches.up(TouchState.MOUSE);
            }else{
                int state=nativeMouseButtons();
                send(ScrcpyWire.touch(down?0:1,-1,lastX,lastY,remoteWidth,remoteHeight,state==0?0:1,button,state));
            }
        }
    }
    private boolean pointer(MotionEvent e){
        int action=e.getActionMasked();
        if(action==MotionEvent.ACTION_CANCEL){ignoreBindingClick=false;mouseEdges(0);return true;}
        if(ignoreBindingClick){
            if(action==MotionEvent.ACTION_UP||e.getButtonState()==0)ignoreBindingClick=false;
            return true;
        }
        int[] point=viewport().map(e.getX(),e.getY(),mouseButtons!=0);
        if(point==null)return true;
        lastX=point[0];lastY=point[1];
        if(bindKey!=0){
            if(action==MotionEvent.ACTION_DOWN||action==MotionEvent.ACTION_BUTTON_PRESS){ignoreBindingClick=true;recordBinding(point);}
            return true;
        }
        if(action==MotionEvent.ACTION_SCROLL) {
            send(ScrcpyWire.scroll(lastX,lastY,remoteWidth,remoteHeight,e.getAxisValue(MotionEvent.AXIS_HSCROLL),
                    e.getAxisValue(MotionEvent.AXIS_VSCROLL),e.getButtonState()));return true;
        }
        if(action==MotionEvent.ACTION_DOWN||action==MotionEvent.ACTION_UP||
                action==MotionEvent.ACTION_BUTTON_PRESS||action==MotionEvent.ACTION_BUTTON_RELEASE){
            int state=e.getButtonState();
            if(action==MotionEvent.ACTION_DOWN&&state==0)state=MotionEvent.BUTTON_PRIMARY;
            mouseEdges(state);return true;
        }
        if(action!=MotionEvent.ACTION_MOVE&&action!=MotionEvent.ACTION_HOVER_MOVE)return false;
        if(touches.held(TouchState.MOUSE))touches.move(TouchState.MOUSE,lastX,lastY);
        else {
            int state=nativeMouseButtons();
            if(state!=0||touches.count()==0)
                send(ScrcpyWire.touch(state==0?7:2,-1,lastX,lastY,remoteWidth,remoteHeight,state==0?0:1,0,state));
        }
        return true;
    }
    private void clipboardMenu(){
        releaseInputs();dialogOpen=true;
        activeDialog=new AlertDialog.Builder(this).setTitle("텍스트 클립보드")
                .setItems(new String[]{"태블릿 → 갤럭시 붙여넣기","태블릿 → 갤럭시 복사만","갤럭시 → 태블릿 가져오기"},(d,which)->{
                    if(which<2)paste(which==0);
                    else{
                        clipboardUntil=SystemClock.elapsedRealtime()+5000;
                        long request=clipboardUntil;
                        send(ScrcpyWire.requestClipboard());
                        main.postDelayed(()->{if(clipboardUntil==request){clipboardUntil=0;toast("가져올 텍스트가 없거나 휴대폰에서 응답하지 않았습니다");}},5000);
                    }
                }).setNegativeButton("취소",null).create();
        activeDialog.setOnDismissListener(d->{dialogOpen=false;activeDialog=null;texture.requestFocus();});
        activeDialog.show();
    }
    private void receiveClipboard(String text){
        if(clipboardUntil==0||SystemClock.elapsedRealtime()>clipboardUntil||!resumed)return;
        clipboardUntil=0;
        if(text.isEmpty()){toast("갤럭시 클립보드가 비어 있습니다");return;}
        ((ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("Galaxy",text));
        toast("태블릿 클립보드에 복사했습니다");
    }
    private void paste(boolean insert){
        ClipboardManager clipboard=(ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
        ClipData data=clipboard.getPrimaryClip();
        CharSequence value=data==null||data.getItemCount()==0?null:data.getItemAt(0).getText();
        if(value==null||value.length()==0){toast("태블릿 클립보드에 텍스트가 없습니다");return;}
        try{send(ScrcpyWire.setClipboard(value.toString(),insert));texture.requestFocus();}
        catch(IllegalArgumentException e){toast(e.getMessage());}
    }
    private void startPicker(Intent intent,int request){
        if(session==null||!session.isReady()||picker||batchBusy)return;
        releaseInputs();picker=true;pickerGeneration=generation;dialogOpen=false;
        session.setVideoVisible(false);
        try{startActivityForResult(intent,request);}
        catch(ActivityNotFoundException e){picker=false;session.setVideoVisible(true);toast("파일 선택 앱이 없습니다");}
    }
    private void pickUpload(){
        startPicker(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true),UPLOAD);
    }
    private void browse(String path){
        if(session==null||!session.isReady()||batchBusy)return;
        final DexSession browsing=session;
        releaseInputs();dialogOpen=true;setTools(false);stop.setEnabled(true);status.setText("갤럭시 파일 목록을 읽는 중");
        browsing.listFiles(path,entries->ui(()->{
            if(session!=browsing)return;
            if(session.isReady()){setTools(true);if(entries!=null)connectedStatus();}
            if(entries==null||!session.isReady()){dialogOpen=false;return;}
            boolean parent=!path.equals("/sdcard");
            ArrayList<String> labels=new ArrayList<>();
            if(parent)labels.add("↰ 상위 폴더");
            for(AdbSync.Entry e:entries)labels.add((e.directory?"▸ ":"")+e.name);
            boolean[] marks=new boolean[labels.size()];
            for(int n=0;n<entries.size();n++){
                AdbSync.Entry e=entries.get(n);
                marks[n+(parent?1:0)]=!e.directory&&chosen.contains(path+"/"+e.name);
            }
            AlertDialog dialog=new AlertDialog.Builder(this).setTitle("파일 선택 · "+path)
                    .setMultiChoiceItems(labels.toArray(new String[0]),marks,(d,index,checked)->{
                        if(parent&&index==0){activeDialog=null;d.dismiss();browse(path.substring(0,path.lastIndexOf('/')));return;}
                        AdbSync.Entry entry=entries.get(index-(parent?1:0));
                        String child=path+"/"+entry.name;
                        if(entry.directory){activeDialog=null;d.dismiss();browse(child);return;}
                        chosen.choose(child,checked);
                        ((AlertDialog)d).getButton(AlertDialog.BUTTON_POSITIVE).setText(saveLocationLabel());
                    }).setNegativeButton("닫기",null).setPositiveButton("저장 위치",null).create();
            activeDialog=dialog;
            dialog.setOnDismissListener(d->{if(activeDialog==dialog){dialogOpen=false;activeDialog=null;texture.requestFocus();}});
            dialog.show();
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setText(saveLocationLabel());
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
                if(chosen.count()==0){toast("받을 파일을 선택하세요");return;}
                downloadPaths.clear();downloadPaths.addAll(chosen.paths());dialog.dismiss();
                startDownloadPicker();
            });
        }));
    }
    private String saveLocationLabel(){return "저장 위치 ("+chosen.count()+")";}
    @Override public void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request!=UPLOAD&&request!=DOWNLOAD&&request!=TREE)return;
        picker=false;dialogOpen=false;
        if(session!=null&&retainedTexture==null)session.setVideoVisible(true);
        texture.requestFocus();scheduleResize();
        if(result!=RESULT_OK||data==null)return;
        Uri target=data.getData();
        if(session==null||pickerGeneration!=generation||!session.isReady()){
            if(request==DOWNLOAD&&target!=null)documents.execute(()->deleteCreatedDocument(target));
            toast("연결이 종료되어 전송을 취소했습니다");return;
        }
        ArrayList<Uri> sources=new ArrayList<>();
        if(request==UPLOAD){
            ClipData selectedFiles=data.getClipData();
            if(selectedFiles!=null)for(int i=0;i<selectedFiles.getItemCount();i++){
                Uri file=selectedFiles.getItemAt(i).getUri();
                if(file!=null&&!sources.contains(file))sources.add(file);
            }
            if(sources.isEmpty()&&target!=null)sources.add(target);
            if(sources.isEmpty())return;
        }else if(target==null||downloadPaths.isEmpty())return;
        transfers=new Transfers(session,request,sources,target,new ArrayList<>(downloadPaths));
        transfers.start(new TransferPlan(transfers.names.length));
    }
    private void startDownloadPicker(){
        if(downloadPaths.isEmpty())return;
        if(downloadPaths.size()==1){
            String name=new File(downloadPaths.get(0)).getName();
            startPicker(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE,name),DOWNLOAD);
        }else startPicker(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE),TREE);
    }
    private void transferAction(){
        if(transfers==null||transfers.owner!=session)return;
        if(batchBusy){
            transfers.plan.cancel();transfers.owner.cancelTransfer();
            transferButton.setEnabled(false);status.setText("파일 전송 취소 중");return;
        }
        Transfers failed=transfers;
        List<Integer> retry=failed.plan.retryIndices();
        if(retry.isEmpty())return;
        StringBuilder names=new StringBuilder();
        for(int index:retry){
            if(names.length()>700){names.append("…");break;}
            names.append("• ").append(failed.names[index]).append('\n');
        }
        releaseInputs();dialogOpen=true;
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("미완료 파일 "+retry.size()+"개")
                .setMessage(names.toString()).setNegativeButton("닫기",null)
                .setNeutralButton("목록 지우기",(d,w)->{
                    if(transfers!=failed||batchBusy)return;
                    transfers=null;transferButton.setVisibility(View.GONE);connectedStatus();
                })
                .setPositiveButton("다시 시도",(d,w)->{
                    if(session!=failed.owner||!session.isReady()||batchBusy)return;
                    if(failed.request==DOWNLOAD){
                        downloadPaths.clear();downloadPaths.addAll(failed.paths);startDownloadPicker();
                    }else failed.start(failed.plan.retry());
                }).create();
        activeDialog=dialog;
        dialog.setOnDismissListener(d->{if(activeDialog==dialog){activeDialog=null;dialogOpen=false;texture.requestFocus();}});
        dialog.show();
    }
    private final class Transfers {
        final DexSession owner;
        final int request;
        final ArrayList<Uri> sources;
        final Uri target;
        final ArrayList<String> paths;
        final String[] names;
        TransferPlan plan;
        Transfers(DexSession owner,int request,ArrayList<Uri> sources,Uri target,ArrayList<String> paths){
            this.owner=owner;this.request=request;this.sources=sources;this.target=target;this.paths=paths;
            names=new String[request==UPLOAD?sources.size():paths.size()];
            for(int i=0;i<names.length;i++)names[i]=request==UPLOAD?"선택한 파일 "+(i+1):paths.get(i);
        }
        void start(TransferPlan jobs){
            plan=jobs;batchBusy=true;transferButton.setEnabled(true);transferButton.setVisibility(View.VISIBLE);
            transferButton.setText("전송 취소");next();
        }
        void next(){
            if(owner!=session||!owner.isReady()||transfers!=this)return;
            final int position=plan.take();
            if(position<0){
                batchBusy=false;
                int pending=plan.total()-plan.success();
                String message=(plan.cancelled()?"전송 취소":"전송 종료")+" · 성공 "+plan.success()+" / "+plan.total()
                        +(pending>0?" · 미완료 "+pending:"");
                transferButton.setVisibility(pending>0?View.VISIBLE:View.GONE);
                transferButton.setEnabled(true);transferButton.setText(String.format(Locale.ROOT,"미완료 다시 시도 (%d)",pending));
                if(pending==0)transfers=null;
                status.setText(message);toast(message);return;
            }
            String label="파일 "+plan.position()+" / "+plan.total();
            status.setText(String.format(Locale.ROOT,"%s · 준비 중",label));
            AdbSync.Progress progress=progress(label,plan);
            documents.execute(()->{
                Uri created=request==DOWNLOAD?target:null;
                try{
                    if(!owner.isReady()||plan.cancelled())throw new IOException("전송 종료");
                    if(request==UPLOAD){
                        Uri source=sources.get(position);
                        String name="file";
                        try(Cursor cursor=getContentResolver().query(source,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){
                            if(cursor!=null&&cursor.moveToFirst()&&!cursor.isNull(0))name=cursor.getString(0);
                        }
                        names[position]=name;
                        InputStream input=getContentResolver().openInputStream(source);
                        if(input==null)throw new IOException("선택한 파일을 열 수 없습니다");
                        owner.transferUpload(input,name,plan,progress,path->complete(path!=null,null));
                    }else{
                        String path=paths.get(position);
                        if(request==TREE){
                            Uri parent=DocumentsContract.buildDocumentUriUsingTree(target,DocumentsContract.getTreeDocumentId(target));
                            created=DocumentsContract.createDocument(getContentResolver(),parent,"application/octet-stream",new File(path).getName());
                        }
                        if(created==null)throw new IOException("새 파일을 만들 수 없습니다");
                        Uri file=created;
                        OutputStream output=getContentResolver().openOutputStream(file,"w");
                        if(output==null)throw new IOException("저장 위치를 열 수 없습니다");
                        owner.transferDownload(path,output,plan,progress,ok->complete(ok,file));
                    }
                }catch(Exception error){
                    if(!plan.cancelled())ui(()->{if(owner==session)toast("전송 시작 실패: "+error.getMessage());});
                    complete(false,created);
                }
            });
        }
        void complete(boolean ok,Uri created){
            if(!ok&&created!=null)deleteCreatedDocument(created);
            ui(()->{if(owner==session&&transfers==this){plan.finish(ok);next();}});
        }
    }
    private void deleteCreatedDocument(Uri uri){try{DocumentsContract.deleteDocument(getContentResolver(),uri);}catch(Exception ignored){}}
    private AdbSync.Progress progress(String label,TransferPlan plan){
        final int active=generation;
        return new AdbSync.Progress(){
            long last;
            public void bytes(long n){
                long now=SystemClock.elapsedRealtime();
                if(now-last>300){
                    last=now;
                    ui(()->{if(active==generation&&!plan.cancelled()&&batchBusy)status.setText(String.format(Locale.KOREA,"%s · %.1f MB",label,n/1048576.0));});
                }
            }
        };
    }
    private void exitDialog(){releaseInputs();dialogOpen=true;activeDialog=new AlertDialog.Builder(this).setMessage("DeX 연결을 종료할까요?").setPositiveButton("종료",(d,w)->{dialogOpen=false;stopManually();}).setNegativeButton("계속 사용",(d,w)->{dialogOpen=false;texture.requestFocus();}).setOnCancelListener(d->{dialogOpen=false;}).show();}
    @Override public void onBackPressed(){if(bindKey!=0){bindKey=0;connectedStatus();toast("위치 지정 취소");}else if(fullScreen)setFullScreen(false);else if(session!=null)exitDialog();else super.onBackPressed();}
    private void help(){new AlertDialog.Builder(this).setTitle("유선 연결 안내").setMessage(
            "1. 이 앱을 화면을 표시할 안드로이드 태블릿에 설치합니다. Android 9 이상, USB 호스트/OTG와 H.264 디코더가 필요합니다. 갤럭시에 앱을 설치할 필요는 없습니다.\n\n"
            +"2. DeX를 지원하는 갤럭시의 개발자 옵션에서 USB 디버깅을 켭니다. USB 데이터 케이블로 두 기기를 연결합니다. 태블릿 쪽 USB 환경설정에서 ‘이 기기’가 USB 제어 주체인지 확인합니다. 필요하면 태블릿 쪽 OTG 어댑터를 사용합니다.\n\n"
            +"3. 앱에서 갤럭시를 선택하고 시작합니다. 태블릿의 USB 접근과 갤럭시의 디버깅 연결을 각각 허용합니다.\n\n"
            +"4. 키보드 설정에서 갤럭시의 물리 키보드 언어를 한국어/영어로 설정합니다. 한/영 버튼, Shift+Space 또는 설정한 전환 키를 사용합니다. 물리 키보드가 동작하지 않으면 종료 후 체크를 해제하고 다시 연결하세요.\n\n"
            +"5. 종료 버튼을 누른 뒤 케이블을 분리합니다. Ctrl+Alt+Esc로 종료 메뉴를 열 수 있습니다.\n\n"
            +"태블릿에 연결한 USB 저장장치는 파일 선택기를 통해 이용합니다. USB 장치 자체의 공유, 마이크 입력, 웹캠, 랜카드 전달은 제공하지 않습니다.\n\n"
            +"실기기 검증 전 개발 빌드입니다. 잠금 화면·DRM 앱은 검은 화면이 나올 수 있습니다.\n\n"
            +"scrcpy 4.1 · Genymobile / Romain Vimont · Apache-2.0\nhttps://github.com/Genymobile/scrcpy").setPositiveButton("확인",null).show();}
    private void ui(Runnable runnable){main.post(()->{if(!isFinishing()&&!isDestroyed())runnable.run();});}
    private void toast(String message){Toast.makeText(this,message,Toast.LENGTH_LONG).show();}
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private TextView text(String value,int size,int color){TextView t=new TextView(this);t.setText(value);t.setTextSize(size);t.setTextColor(color);t.setPadding(0,dp(5),0,dp(5));return t;}
    private Button button(String value,Runnable action){Button b=new Button(this);b.setText(value);b.setAllCaps(false);b.setTextColor(INK);b.setOnClickListener(v->action.run());return b;}
    private void tool(String label,Runnable action){toolsBar.addView(button(label,action));}
    private Spinner spinner(String[] labels){Spinner s=new Spinner(this);s.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,labels));return s;}
    private GradientDrawable round(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
    @Override public void onSurfaceTextureAvailable(SurfaceTexture value,int w,int h){
        if(retainedTexture!=null){texture.setSurfaceTexture(retainedTexture);retainedTexture=null;}
        else surface=new Surface(value);
        if(session!=null&&!picker)session.setVideoVisible(true);updateTransform();main.removeCallbacks(tryReconnect);main.postDelayed(tryReconnect,500);
        main.removeCallbacks(startAttached);main.postDelayed(startAttached,500);scheduleResize();
    }
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture value,int w,int h){updateTransform();}
    @Override public void onSurfaceTextureUpdated(SurfaceTexture value){}
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture value){
        if(picker&&session!=null){session.setVideoVisible(false);retainedTexture=value;return false;}
        if(session!=null)session.stop("태블릿 화면이 닫혀 연결을 종료합니다");if(surface!=null){surface.release();surface=null;}return true;
    }
    @Override protected void onResume(){
        super.onResume();resumed=true;
        if(session!=null&&!picker&&retainedTexture==null)session.setVideoVisible(true);
        if(!busy){main.removeCallbacks(tryReconnect);main.postDelayed(tryReconnect,500);
            main.removeCallbacks(startAttached);main.postDelayed(startAttached,500);}
        scheduleResize();
    }
    @Override protected void onPause(){resumed=false;clipboardUntil=0;releaseInputs();super.onPause();}
    @Override protected void onStop(){
        super.onStop();
        if(!picker){
            cancelReconnect();
            if(session!=null)session.stop("앱이 화면에서 닫혀 연결을 종료했습니다");
            else if(busy)idle("앱이 화면에서 닫혀 연결을 취소했습니다");
        }
    }
    @Override protected void onDestroy(){
        cancelReconnect();main.removeCallbacks(updateStats);main.removeCallbacks(fitDisplay);main.removeCallbacks(endSwipe);documents.shutdown();
        if(session!=null)session.close();
        if(surface!=null){surface.release();surface=null;}
        if(retainedTexture!=null){retainedTexture.release();retainedTexture=null;}
        unregisterReceiver(usbEvents);super.onDestroy();
    }
}
