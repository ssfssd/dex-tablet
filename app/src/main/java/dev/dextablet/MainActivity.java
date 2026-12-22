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
    private static final int UPLOAD=40,DOWNLOAD=41,TREE=42,EXPORT=43,IMPORT=44,SEND_FOLDER=45,GET_FOLDER=46;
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
    private ControllerBridge controllers;
    private MappingOverlay mapping;
    private PerformanceGraph graph;
    private Button doneEditing,moreSettings;
    private boolean editing,keepAlive,manualStop,retriedHid,retriedCodec,autoGame,startedApp;
    private String foregroundApp="",battery="확인 중",assessment="";
    private int rateChanges;
    private boolean codecIssue;
    private void checkCodec(){
        if(!codecIssue||retriedCodec||!resumed||batchBusy||transfers!=null||picker||dialogOpen||editing||manualStop||
                session==null||!session.isReady()||!sessionDisplayed||reduced!=null)return;
        tryFallback();
        if(reduced==null)return;
        restoreFull=fullScreen;restoreMute=muted;forwardInput=false;releaseInputs();
        setTools(false);stop.setEnabled(true);session.stop("H.264 호환 모드로 전환 중");
    }
    private long measureAt,nextClipboard;
    private final ClipSync sync=new ClipSync();
    private final ClipboardManager.OnPrimaryClipChangedListener copied=this::onCopied;
    private final Runnable dimButton=()->{
        if(fullScreen&&options.hideControl)leaveFull.setAlpha(.16f);
    };
    private long clipboardUntil;
    private AlertDialog activeDialog,subDialog;
    private final Runnable updateStats=new Runnable(){
        @Override public void run(){
            boolean running=session!=null&&sessionDisplayed&&session.isReady();
            hud.setVisibility(running&&options.stats&&!editing?View.VISIBLE:View.GONE);
            graph.setVisibility(hud.getVisibility());
            if(!running)return;
            long now=SystemClock.elapsedRealtime();
            session.tick(now,resumed&&options.autoProfile&&options.games.hasLinked()&&!editing&&!dialogOpen&&!picker);
            if(!resumed||picker){measureAt=0;pressure.reset();main.postDelayed(this,1000);return;}
            if(options.stats&&!editing){
                hud.setText(String.format(Locale.ROOT,"%s\n%d × %d · %s · 상한 %.1f Mbps%s\n%s",
                        session.performance(),remoteWidth,remoteHeight,codecName(),pendingConfig.bitRate/1e6,
                        options.game?" · "+options.games.name():"",batteryLabel()));
                graph.update(session.samples());
            }
            if(measureAt!=0&&now>=measureAt){
                assessment=assess();measureAt=0;
                if(!assessment.startsWith("활동 표본 부족")&&hasWindowFocus()&&!editing&&!batchBusy)toast(assessment);
            }
            if(syncActive()&&now>=nextClipboard&&clipboardUntil==0){
                nextClipboard=now+1500;send(ScrcpyWire.requestClipboard());
            }
            if(codecIssue)checkCodec();else if(options.adaptive)checkQuality();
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
                if(session!=null&&device!=null&&session.matches(device)){manualStop=true;reduced=null;session.stop("USB 케이블 연결이 해제되었습니다");}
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
        controllers=new ControllerBridge(this,this::send);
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
        tool("앱 독",this::appDock);
        tool("성능",this::performanceMenu);
        tool("영상 새로고침",this::refreshVideo);
        tool("폰 화면",this::screenPower);
        tool("게임 매핑",this::gameSettings);
        tool("게임 전환",this::toggleGame);
        tool("마우스 시점",this::toggleLook);
        tool("뒤로",()->tapKey(KeyEvent.KEYCODE_BACK)); tool("홈",()->tapKey(KeyEvent.KEYCODE_HOME)); tool("최근 앱",()->tapKey(KeyEvent.KEYCODE_APP_SWITCH));
        tool("한/영",()->tapKey(KeyEvent.KEYCODE_LANGUAGE_SWITCH));
        tool("키보드 설정",()->send(new byte[]{15}));
        tool("키·연결 설정",this::connectionOptions);
        tool("클립보드",this::clipboardMenu);
        tool("폴더 보내기",this::pickFolder);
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
        mapping=new MappingOverlay(this,this::bindingName);viewer.addView(mapping,new FrameLayout.LayoutParams(-1,-1));
        viewer.setOnDragListener(this::dropFiles);
        texture.setOnCapturedPointerListener((v,event)->capturedMouse(event));
        texture.setOnTouchListener((v,event)->touch(event)); texture.setOnGenericMotionListener((v,event)->mouse(event));
        viewer.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            updateTransform();fitSetup();positionControl();
            if(r-l!=or-ol||b-t!=ob-ot)scheduleResize();
        });
        screenLabel=text("휴대폰의 DeX 화면이 여기에 표시됩니다",17,MUTED); screenLabel.setGravity(Gravity.CENTER);
        viewer.addView(screenLabel,new FrameLayout.LayoutParams(-1,-1)); screenLabel.setClickable(false);
        hud=text("",12,ACCENT);hud.setBackgroundColor(0xc4101722);hud.setPadding(dp(10),dp(6),dp(10),dp(6));
        hud.setVisibility(View.GONE);viewer.addView(hud,new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.START));
        graph=new PerformanceGraph(this);graph.setVisibility(View.GONE);
        viewer.addView(graph,new FrameLayout.LayoutParams(dp(288),dp(86),Gravity.BOTTOM|Gravity.START));
        leaveFull=button("☰",this::quickTools);leaveFull.setVisibility(View.GONE);
        leaveFull.setContentDescription("빠른 도구 · 끌어서 이동");leaveFull.setTextSize(21);
        leaveFull.setBackground(round(0xff213450,22));leaveFull.setPadding(0,0,0,0);
        viewer.addView(leaveFull,new FrameLayout.LayoutParams(dp(48),dp(48),Gravity.LEFT|Gravity.TOP));
        attachControl();
        doneEditing=button("위치 편집 완료",()->setEditing(false));doneEditing.setVisibility(View.GONE);
        viewer.addView(doneEditing,new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.CENTER_HORIZONTAL));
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
        LinearLayout presets=new LinearLayout(this);card.addView(presets);
        String[] presetNames={"사무용","게임용","고화질","폰 게임"};
        for(int i=0;i<presetNames.length;i++){
            final int index=i;
            Button preset=button(presetNames[i],()->preset(index));
            preset.setMinWidth(0);preset.setMinimumWidth(0);preset.setTextSize(13);preset.setPadding(0,0,0,0);
            presets.addView(preset,new LinearLayout.LayoutParams(0,-2,1));
        }
        qualityChoice=spinner(new String[]{"자동 · 60 FPS 우선","고화질 · 긴 변 최대 2560","가볍게 · 최대 1280 / 30 FPS",
                "사용자 지정 · 고급 설정","부드러움 우선 · 최대 90 FPS","사무용 · 최대 60 FPS / 8 Mbps","저지연 게임 · 최대 120 FPS"});
        card.addView(qualityChoice);
        advanced=button("",this::showAdvanced);updateAdvanced();card.addView(advanced);
        card.addView(text("3  실행 방식",14,ACCENT));
        modeChoice=spinner(new String[]{"가상화면 · 권장", "보조화면 · 호환 모드","폰 화면 미러링 · 모바일 게임"}); card.addView(modeChoice);
        moreSettings=button("",this::connectionOptions);card.addView(moreSettings);updateAdvanced();
        audioChoice=new CheckBox(this); audioChoice.setText("갤럭시 소리를 태블릿에서 재생"); audioChoice.setTextColor(INK); audioChoice.setChecked(true); card.addView(audioChoice);
        hidChoice=new CheckBox(this); hidChoice.setText("물리 키보드 전달 · 한글/단축키 권장"); hidChoice.setTextColor(INK); hidChoice.setChecked(true); card.addView(hidChoice);
        lowChoice=checkBox("저지연 모드 · 최신 화면 우선",true);card.addView(lowChoice);
        resizeChoice=checkBox("전체 화면과 회전에 가상화면 크기 맞춤",true);card.addView(resizeChoice);
        adaptiveChoice=checkBox("성능 자동 조절 · 해상도와 최대 FPS",false);card.addView(adaptiveChoice);
        card.addView(text("크기 맞춤이 켜진 가상화면은 연결을 유지하며 줄입니다. 이후 FPS·비트레이트 변경은 최대 3번 다시 연결하며 창 배치가 달라질 수 있습니다. 보조화면에서는 적용되지 않습니다.",13,MUTED));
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
        if(moreSettings!=null)moreSettings.setText("키·연결 설정  ·  "+(options.hevc?"H.265 우선":"H.264")+"  ·  최소 "+options.floor+" px");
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
    private void saveChoices(){
        if(!sessionDisplayed)return;
        boolean current=options.game;
        if(autoGame)options.game=false;
        try{options.save(this,profileKey);}finally{options.game=current;}
    }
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
                    options.retainPersonalSettings(saved);configureSession();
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
        manualStop=retriedHid=retriedCodec=startedApp=false;rateChanges=0;
        try{
            pendingConfig=options.config(viewer.getWidth(),viewer.getHeight(),tabletCapabilities,maxRefresh(),options.hevc);
            if(options.hevc&&!pendingConfig.hevc)toast("이 설정에서 H.265를 지원하지 않아 H.264를 사용합니다");
        }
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
        codecIssue=false;sessionDisplayed=false;toolbarFrame.setVisibility(View.VISIBLE);
        setupPanel.setVisibility(View.GONE); screenLabel.setVisibility(View.VISIBLE); screenLabel.setText("DeX 화면 준비 중…");
        usingHid=pendingConfig.hid; muted=false; keyboard.release();sdkKeys.clear();stop.setEnabled(true);
        lastResizeW=lastResizeH=0;pressure.reset();foregroundApp=assessment="";battery="확인 중";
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
                if(pendingConfig==null)return;
                codecIssue=StreamOptions.codecConstrained(pendingConfig.hevc,pendingConfig.mirror,
                    lastResizeW>0?lastResizeW:pendingConfig.width,lastResizeH>0?lastResizeH:pendingConfig.height,
                    width,height,options.floor);
                releaseInputs();remoteWidth=width;remoteHeight=height;options.games.aspect(width,height);updateTransform();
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
                beginExtras();
                refreshStats();requestRate(pendingConfig.fps);scheduleResize();connectedStatus();
                if(profileKey==null)toast("기기 식별이 불가능해 자동 연결과 기기별 설정 저장을 사용할 수 없습니다");
            });}
            public void hidUnavailable(){update(()->{
                usingHid=false;controllers.enable(false);releaseInputs();
                toast("물리 입력을 열 수 없어 일반 키보드로 전환했습니다. 게임패드 전달은 중단합니다");
            });}
            public void foreground(String name){update(()->followApp(name));}
            public void battery(String state){update(()->battery=state);}
            public void clipboard(String text){update(()->receiveClipboard(text));}
            public void resetInput(){update(()->{clearInputs();toast("입력이 밀려 눌린 키를 해제했습니다");});}
            public void warning(String message){update(()->{status.setText(message);toast(message);});}
            public void failed(Exception error){update(()->status.setText("연결 오류: "+error.getMessage()));}
            public void stopped(String message){update(()->{
                if(session!=null)lastReport=session.diagnosticReport();
                endExtras();
                if(!manualStop&&reduced==null&&session!=null&&session.streamStarted()&&(!sessionDisplayed||codecIssue||session.hidFailed()))tryFallback();
                if(reduced!=null&&restartReduced())return;
                session=null;idle(message);
                if(retry.waiting()&&resumed)main.postDelayed(tryReconnect,retry.delayMs());
            });}
        });
        session=created;created.start();
    }
    private void idle(String message) {
        endExtras();
        reduced=null;restoreFull=restoreMute=false;main.removeCallbacks(fitDisplay);pressure.reset();
        generation++;busy=false;forwardInput=false;selected=null;pendingConfig=null;clearInputs();
        if(subDialog!=null){subDialog.dismiss();subDialog=null;}
        if(activeDialog!=null){activeDialog.dismiss();activeDialog=null;}
        dialogOpen=false;sessionDisplayed=false;batchBusy=false;clipboardUntil=0;
        if(transfers!=null)transfers.plan.cancel();
        if(scanning!=null)scanning.cancel();scanning=null;releaseDrop();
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
                pendingConfig.fps,pendingConfig.decoder,tabletCapabilities.codec(pendingConfig.hevc));
        if(size==null||(size[0]==lastResizeW&&size[1]==lastResizeH))return;
        lastResizeW=size[0];lastResizeH=size[1];
        if(size[0]==remoteWidth&&size[1]==remoteHeight)return;
        releaseInputs();send(ScrcpyWire.resize(size[0],size[1]));
    }
    private void checkQuality(){
        long now=SystemClock.elapsedRealtime();
        if(now<adaptAfter||rateChanges>=3||!resumed||!hasWindowFocus()||picker||dialogOpen||transfers!=null||
                editing||batchBusy||bindKey!=0||pendingConfig.overlay||reduced!=null){
            pressure.reset();return;
        }
        if(!session.overloaded(pressure,now))return;
        int current=Math.max(remoteWidth,remoteHeight);
        int edge=Math.max(Math.min(current,options.floor),AdaptiveQuality.nextEdge(current));
        DisplayProfile.DecoderSupport support=tabletCapabilities.codec(pendingConfig.hevc);
        int[] target=edge<current?DisplayProfile.fit(remoteWidth,remoteHeight,edge,pendingConfig.fps,pendingConfig.decoder,support):null;
        if(target!=null&&Math.max(target[0],target[1])<options.floor)target=null;
        if(target!=null&&pendingConfig.flex){
            int prior=pendingConfig.edgeLimit,active=generation,oldWidth=remoteWidth,oldHeight=remoteHeight;
            pendingConfig.edgeLimit=edge;lastResizeW=target[0];lastResizeH=target[1];
            adaptAfter=now+10000;releaseInputs();send(ScrcpyWire.resize(target[0],target[1]));
            toast("연결 유지 · "+target[0]+" × "+target[1]+"로 조절 요청");
            main.postDelayed(()->{
                if(generation!=active||!sessionDisplayed||pendingConfig==null||codecIssue)return;
                if(remoteWidth==oldWidth&&remoteHeight==oldHeight){
                    pendingConfig.edgeLimit=prior;pendingConfig.flex=false;
                    toast("크기 변경에 응답이 없어 이 연결에서는 화면 맞춤을 중단합니다");
                }else{adjustments++;connectedStatus();}
            },4500);
            return;
        }
        if(profileKey==null)return;
        int fps=target==null?AdaptiveQuality.nextFps(pendingConfig.fps):pendingConfig.fps;
        if(target==null&&fps==pendingConfig.fps)return;
        DexSession.Config c=new DexSession.Config();
        c.width=target==null?remoteWidth:target[0];c.height=target==null?remoteHeight:target[1];
        c.edgeLimit=Math.max(c.width,c.height);
        c.dpi=Math.max(100,pendingConfig.dpi*c.edgeLimit/current);
        c.fps=fps;c.bitRate=AdaptiveQuality.lowerRate(pendingConfig.bitRate);
        c.decoder=support.decoder(c.width,c.height,fps);
        if(c.decoder==null)return;
        c.flex=pendingConfig.flex;c.mirror=pendingConfig.mirror;c.hevc=pendingConfig.hevc;
        c.lowLatency=pendingConfig.lowLatency;c.hid=usingHid;c.controller=pendingConfig.controller&&!session.hidFailed();
        c.audio=pendingConfig.audio;
        reduced=c;restoreFull=fullScreen;restoreMute=muted;rateChanges++;adjustments++;
        releaseInputs();forwardInput=false;setTools(false);stop.setEnabled(true);
        toast(String.format(Locale.KOREA,"지속적인 지연 감지 · %d × %d / %d FPS / %.1f Mbps로 다시 연결합니다",c.width,c.height,fps,c.bitRate/1e6));
        session.stop("성능 자동 조절 중");
    }
    private boolean restartReduced(){
        if(selected==null||!resumed||!usbManager.hasPermission(selected)||!Objects.equals(profileKey,DeviceProfile.key(selected))
                ||surface==null||!surface.isValid())return false;
        UsbDevice actual=usbManager.getDeviceList().get(selected.getDeviceName());
        if(actual==null||!usbManager.hasPermission(actual)||actual.getDeviceId()!=selected.getDeviceId()
                ||!Objects.equals(profileKey,DeviceProfile.key(actual)))return false;
        selected=actual;session=null;pendingConfig=reduced;reduced=null;
        sessionDisplayed=false;clearInputs();refreshStats();openSession();
        if(fullScreen)toolbarFrame.setVisibility(View.GONE);
        return true;
    }
    private int maxRefresh(){
        Display display=getWindowManager().getDefaultDisplay();
        int max=Math.round(display.getRefreshRate());
        for(Display.Mode mode:display.getSupportedModes())max=Math.max(max,Math.round(mode.getRefreshRate()));
        return max;
    }
    private void preset(int which){
        readChoices();
        options.mode=which==3?2:0;
        options.quality=which==0?DisplayProfile.OFFICE:which==2?DisplayProfile.SHARP:DisplayProfile.GAME;
        options.hevc=which==2;options.lowLatency=true;options.resize=true;
        showChoices(options);
        toast(new String[]{"사무용 DeX · 최대 1920 / 60 FPS","게임용 DeX · 최대 1920 / 120 FPS",
                "고화질 DeX · 최대 2560 / 60 FPS · H.265 우선","폰 화면 미러링 · 최대 120 FPS"}[which]);
    }
    private void tryFallback(){
        if(selected==null||!resumed||!usbManager.hasPermission(selected)||pendingConfig==null||batchBusy||transfers!=null)return;
        if(!codecIssue&&session.hidFailed()&&!retriedHid&&(pendingConfig.hid||pendingConfig.controller)){
            retriedHid=true;
            reduced=pendingConfig;reduced.hid=reduced.controller=false;
            toast("물리 입력 없이 한 번 다시 연결합니다");
        }else if(pendingConfig.hevc&&!retriedCodec){
            retriedCodec=true;
            try{
                reduced=options.config(viewer.getWidth(),viewer.getHeight(),tabletCapabilities,maxRefresh(),false);
                if(retriedHid)reduced.hid=reduced.controller=false;
                toast(codecIssue?"H.265에서 요청한 크기를 지원하지 않아 H.264로 다시 연결합니다":"H.265 첫 화면을 받지 못해 H.264로 다시 연결합니다");
            }catch(IllegalArgumentException unavailable){reduced=null;}
        }
    }
    private void beginExtras(){
        options.games.aspect(remoteWidth,remoteHeight);updateMap();
        controllers.enable(pendingConfig.controller&&!session.hidFailed());
        measureAt=options.autoMeasure?SystemClock.elapsedRealtime()+15500:0;
        sync.pause();nextClipboard=0;
        watchClipboard();
        updateBackground();
        if(!startedApp&&StreamOptions.packageName(options.startup)){
            final int active=generation;
            main.postDelayed(()->{
                if(active==generation&&sessionDisplayed&&resumed&&!dialogOpen&&!picker&&session.isReady()){
                    startedApp=true;launch(options.startup);
                }
            },650);
        }
    }
    private void endExtras(){
        if(controllers!=null)controllers.enable(false);
        ConnectionService.end(this);keepAlive=false;
        if(mapping!=null){editing=false;doneEditing.setVisibility(View.GONE);mapping.setVisibility(View.GONE);}
        if(autoGame){options.game=false;autoGame=false;}
        main.removeCallbacks(dimButton);
        sync.pause();measureAt=0;
        ((ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).removePrimaryClipChangedListener(copied);
    }
    private void updateBackground(){
        if(!sessionDisplayed||!options.background){
            ConnectionService.end(this);keepAlive=false;
        }else if(!keepAlive&&resumed){
            keepAlive=selected!=null&&usbManager.hasPermission(selected)&&ConnectionService.keep(this);
            if(!keepAlive)keepFailed();
        }
    }
    void keepFailed(){
        keepAlive=false;ConnectionService.end(this);toast("백그라운드 연결 유지가 허용되지 않았습니다");
        if(!resumed&&!picker)stopManually();
    }
    void endFromNotification(){if(session!=null)stopManually();}
    private String codecName(){return pendingConfig.hevc?"H.265":"H.264";}
    private String batteryLabel(){
        BatteryManager manager=getSystemService(BatteryManager.class);
        int level=manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
        int state=manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_STATUS);
        return "폰 "+battery+"  /  태블릿 "+PhoneInfo.battery(level,100,state);
    }
    private String assess(){
        return Tuning.assess(session.samples(),pendingConfig.fps,Math.max(remoteWidth,remoteHeight),options.floor);
    }
    private void performanceMenu(){
        releaseInputs();dialogOpen=true;
        String score=measureAt==0?(assessment.isEmpty()?assess():assessment):"측정 중 · 창을 움직이거나 영상을 재생하세요.";
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("성능과 배터리")
            .setMessage(codecName()+" · "+remoteWidth+" × "+remoteHeight+" · 최대 "+pendingConfig.fps+" FPS\n"
                    +session.performance()+"\n"+batteryLabel()+"\n\n"+score+"\n\n그래프는 최근 60개 표본입니다. 간격과 디코딩은 95백분위(ms)입니다.")
            .setPositiveButton(options.stats?"그래프 끄기":"그래프 켜기",(d,w)->{
                options.stats=!options.stats;statsChoice.setChecked(options.stats);saveChoices();refreshStats();
            }).setNeutralButton("15초 재측정",(d,w)->{
                assessment="";measureAt=SystemClock.elapsedRealtime()+15500;
                toast("15초간 화면을 움직인 뒤 성능에서 결과를 확인하세요");
            }).setNegativeButton("닫기",null).create();
        showPanel(dialog);
    }
    private void showPanel(AlertDialog dialog){
        releaseInputs();dialogOpen=true;activeDialog=dialog;
        dialog.setOnDismissListener(d->{
            if(activeDialog==dialog){dialogOpen=false;activeDialog=null;if(sessionDisplayed)texture.requestFocus();}
        });
        dialog.show();
    }
    private void refreshVideo(){
        if(sessionDisplayed){send(ScrcpyWire.refresh());toast("갤럭시에 새 영상 프레임을 요청했습니다");}
    }
    private void screenPower(){
        if(pendingConfig.overlay){toast("보조화면 모드에서는 폰 화면 전원을 제어할 수 없습니다");return;}
        showPanel(new AlertDialog.Builder(this).setTitle("갤럭시 화면 전원")
                .setMessage("화면만 제어합니다. 기기 잠금은 해제하지 않습니다. 반응이 없으면 폰 전원 버튼으로 켜세요.")
                .setPositiveButton("켜기",(d,w)->send(ScrcpyWire.power(true)))
                .setNeutralButton("끄기",(d,w)->send(ScrcpyWire.power(false))).setNegativeButton("취소",null).create());
    }
    private void revealControl(){
        main.removeCallbacks(dimButton);leaveFull.setAlpha(options.opacity/100f);
        if(options.hideControl)main.postDelayed(dimButton,3500);
    }
    private void positionControl(){
        if(!fullScreen||leaveFull==null)return;
        leaveFull.setX(Math.max(0,viewer.getWidth()-leaveFull.getWidth())*options.controlX/10000f);
        leaveFull.setY(Math.max(0,viewer.getHeight()-leaveFull.getHeight())*options.controlY/10000f);
    }
    private void attachControl(){
        leaveFull.setOnTouchListener(new View.OnTouchListener(){
            private float downX,downY,x,y;
            private boolean moved;
            public boolean onTouch(View v,MotionEvent event){
                int action=event.getActionMasked();
                float dx=event.getRawX()-downX,dy=event.getRawY()-downY;
                if(action==MotionEvent.ACTION_DOWN){
                    revealControl();downX=event.getRawX();downY=event.getRawY();x=v.getX();y=v.getY();moved=false;
                }else if(action==MotionEvent.ACTION_MOVE){
                    if(Math.hypot(dx,dy)>ViewConfiguration.get(MainActivity.this).getScaledTouchSlop())moved=true;
                    if(moved){
                        options.controlX=Math.max(0,Math.min(10000,Math.round((x+dx)*10000/Math.max(1,viewer.getWidth()-v.getWidth()))));
                        options.controlY=Math.max(0,Math.min(10000,Math.round((y+dy)*10000/Math.max(1,viewer.getHeight()-v.getHeight()))));
                        positionControl();
                    }
                }else if(action==MotionEvent.ACTION_UP){if(moved)saveChoices();else v.performClick();revealControl();}
                return true;
            }
        });
    }
    private void quickTools(){
        if(!sessionDisplayed||!fullScreen)return;
        if(editing)setEditing(false);
        boolean manage=transfers!=null||scanning!=null;
        String[] names={"전체 화면 나가기","앱 독","뒤로","홈","게임 매핑","매핑 표시 전환","성능","영상 새로고침","폰 화면",
                "클립보드","키·연결 설정",manage?"전송 관리":"파일 보내기","연결 종료"};
        Runnable[] actions={()->setFullScreen(false),this::appDock,()->tapKey(KeyEvent.KEYCODE_BACK),
                ()->tapKey(KeyEvent.KEYCODE_HOME),this::gameSettings,this::toggleOverlay,this::performanceMenu,
                this::refreshVideo,this::screenPower,this::clipboardMenu,this::connectionOptions,
                ()->{if(manage)transferAction();else pickUpload();},this::exitDialog};
        GridLayout grid=new GridLayout(this);grid.setColumnCount(3);grid.setPadding(dp(8),dp(4),dp(8),dp(4));
        ScrollView scroll=new ScrollView(this);scroll.addView(grid);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("빠른 도구").setView(scroll).setNegativeButton("닫기",null).create();
        for(int i=0;i<names.length;i++){
            final Runnable action=actions[i];
            Button b=button(names[i],()->{dialog.dismiss();if(sessionDisplayed)action.run();});
            b.setTextSize(13);b.setPadding(dp(4),dp(4),dp(4),dp(4));b.setMinimumWidth(0);
            GridLayout.LayoutParams params=new GridLayout.LayoutParams();params.width=0;
            params.columnSpec=GridLayout.spec(GridLayout.UNDEFINED,1f);params.height=dp(60);grid.addView(b,params);
        }
        showPanel(dialog);
    }
    private void connectionOptions(){
        if(!sessionDisplayed)readChoices();
        LinearLayout card=new LinearLayout(this);card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(20),dp(8),dp(20),dp(8));ScrollView scroll=new ScrollView(this);scroll.addView(card);
        card.addView(text("영상과 연결",16,ACCENT));
        CheckBox hevc=checkBox("H.265 우선 · 호환되지 않으면 H.264",options.hevc);
        card.addView(hevc);
        card.addView(text("자동 조절 시 긴 변 하한 · 하드웨어와 화면 크기 내에서 적용",13,MUTED));
        int[] limits={960,1280,1600,1920};
        Spinner floor=spinner(new String[]{"960 px","1280 px","1600 px","1920 px"});
        for(int i=0;i<limits.length;i++)if(limits[i]==options.floor)floor.setSelection(i);
        card.addView(floor);
        CheckBox measure=checkBox("연결 후 15초 측정과 설정 추천",options.autoMeasure);
        CheckBox background=checkBox("다른 앱을 열어도 USB 연결 유지",options.background);
        card.addView(measure);card.addView(background);
        card.addView(text("연결 중 알림을 표시합니다. 백그라운드에서는 영상 표시와 클립보드 동기화를 멈춥니다.",13,MUTED));
        CheckBox clipboard=checkBox("앞에 열려 있을 때 텍스트 양방향 동기화",options.clipSync);
        card.addView(clipboard);
        card.addView(text("복사한 텍스트가 상대 기기의 클립보드를 덮어씁니다. 태블릿의 민감 표시 항목은 제외됩니다. 폰의 비밀번호·인증번호는 구별할 수 없습니다.",13,MUTED));
        card.addView(text("키와 게임",16,ACCENT));
        CheckBox controller=checkBox("USB·블루투스 게임패드 전달 · UHID",options.controller);
        CheckBox auto=checkBox("연결한 앱에 맞춰 게임 프로필 자동 전환",options.autoProfile);
        card.addView(controller);card.addView(auto);
        card.addView(button("앱 단축키 설정",this::hotkeyMenu));
        card.addView(text("전체 화면 빠른 도구",16,ACCENT));
        CheckBox hide=checkBox("조작하지 않으면 버튼을 흐리게 숨김",options.hideControl);
        card.addView(hide);
        int[] opacity={options.opacity};slider(card,"버튼 불투명도",options.opacity,25,100,5,n->opacity[0]=n);
        if(sessionDisplayed)card.addView(text("코덱 변경은 다음 연결에서 적용됩니다.",13,MUTED));
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("키·연결 설정").setView(scroll)
                .setNegativeButton("취소",null).setPositiveButton("적용",(d,w)->{
                    boolean ask=background.isChecked()&&!options.background;
                    options.hevc=hevc.isChecked();options.floor=limits[floor.getSelectedItemPosition()];
                    options.autoMeasure=measure.isChecked();options.background=background.isChecked();
                    options.clipSync=clipboard.isChecked();options.controller=controller.isChecked();
                    options.autoProfile=auto.isChecked();options.hideControl=hide.isChecked();options.opacity=opacity[0];
                    if(ask&&Build.VERSION.SDK_INT>=33&&checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                            !=android.content.pm.PackageManager.PERMISSION_GRANTED)
                        requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},73);
                    if(sessionDisplayed){
                        if(!options.autoMeasure)measureAt=0;
                        pendingConfig.controller=options.controller;
                        controllers.enable(options.controller&&!session.hidFailed());
                        updateBackground();sync.pause();watchClipboard();revealControl();foregroundApp="";
                    }
                    updateAdvanced();saveChoices();
                }).create();
        showPanel(dialog);
    }
    private int modifiers(KeyEvent e){
        return (e.isCtrlPressed()?1:0)|(e.isAltPressed()?2:0)|(e.isShiftPressed()?4:0)|(e.isMetaPressed()?8:0);
    }
    private String shortcut(int index){
        int mask=options.shortcuts.mask(index),code=options.shortcuts.key(index);
        return code==0?"사용 안 함":((mask&1)!=0?"Ctrl+":"")+((mask&2)!=0?"Alt+":"")+
                ((mask&4)!=0?"Shift+":"")+((mask&8)!=0?"Meta+":"")+bindingName(code);
    }
    private void hotkeyMenu(){
        String[] labels=Hotkeys.NAMES.clone();
        for(int i=0;i<labels.length;i++)labels[i]+="  ·  "+shortcut(i);
        subDialog=new AlertDialog.Builder(this).setTitle("앱 단축키 · 즉시 적용")
                .setItems(labels,(d,index)->captureShortcut(index))
                .setNeutralButton("기본값 복원",(d,w)->{
                    options.shortcuts=new Hotkeys();options.shortcuts.protectLegacy(options.games.mappedKeys());
                    saveChoices();hotkeyMenu();
                }).setNegativeButton("닫기",null).show();
    }
    private void captureShortcut(int action){
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(Hotkeys.NAMES[action])
                .setMessage("키 또는 Ctrl, Alt, Shift, Meta와 함께 누르세요. 전원·음량·뒤로 키는 사용할 수 없습니다.")
                .setNeutralButton("사용 안 함",(d,w)->{options.shortcuts.bind(action,0,0);saveChoices();hotkeyMenu();})
                .setNegativeButton("취소",null).create();
        dialog.setOnKeyListener((d,key,e)->{
            if(key==KeyEvent.KEYCODE_BACK||key==KeyEvent.KEYCODE_POWER||key==KeyEvent.KEYCODE_VOLUME_DOWN||
                    key==KeyEvent.KEYCODE_VOLUME_UP)return false;
            if(e.getAction()!=KeyEvent.ACTION_DOWN||key<=0||e.getRepeatCount()>0||KeyEvent.isModifierKey(key))return true;
            if(modifiers(e)==0&&options.games.mappedKeys().contains(key)){toast("게임 키로 사용 중입니다. 조합 키를 지정하세요");return true;}
            try{
                options.shortcuts.bind(action,key,modifiers(e));saveChoices();dialog.dismiss();hotkeyMenu();
            }catch(IllegalArgumentException conflict){toast(conflict.getMessage());}
            return true;
        });
        subDialog=dialog;dialog.show();
    }
    private void updateMap(){
        if(mapping!=null)mapping.display(gameProfile(),viewport(),sessionDisplayed&&options.showMap&&bindKey==0,editing);
    }
    private void setEditing(boolean edit){
        if(edit&&(gameProfile().mapping.isEmpty()&&!gameProfile().stick&&!gameProfile().look)){
            toast("먼저 게임 매핑에서 키나 조이스틱을 추가하세요");return;
        }
        releaseInputs();bindKey=0;editing=edit;
        doneEditing.setVisibility(edit?View.VISIBLE:View.GONE);setTools(!edit);
        if(edit){toast("표시된 키를 원하는 위치로 끌어 옮기세요");hud.setVisibility(View.GONE);graph.setVisibility(View.GONE);}
        else{saveChoices();texture.requestFocus();refreshStats();}
        updateMap();
    }
    private void toggleOverlay(){
        options.showMap=!options.showMap;saveChoices();updateMap();
        toast(options.showMap?"게임 키 표시 켜짐":"게임 키 표시 꺼짐");
    }
    private void followApp(String name){
        if(!sessionDisplayed||!resumed||editing||dialogOpen||picker||bindKey!=0||!options.autoProfile||name.equals(foregroundApp))return;
        foregroundApp=name;
        if(options.games.linked(name)>=0){
            releaseInputs();
            options.games.activate(name);
            if(!options.game)autoGame=true;
            options.game=true;saveChoices();connectedStatus();updateMap();toast("게임 프로필 · "+options.games.name());
        }else if(autoGame){
            releaseInputs();autoGame=false;options.game=false;saveChoices();connectedStatus();updateMap();
        }
    }
    private void launch(String name){
        if(!sessionDisplayed||!StreamOptions.packageName(name))return;
        send(ScrcpyWire.startApp(name));
        main.post(()->{if(sessionDisplayed)followApp(name);});
    }
    private void appDock(){
        if(!sessionDisplayed)return;
        LinearLayout card=new LinearLayout(this);card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14),dp(6),dp(14),dp(8));
        ScrollView scroll=new ScrollView(this);scroll.addView(card);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("갤럭시 앱 독").setView(scroll).setNegativeButton("닫기",null).create();
        card.addView(text("연결할 때 실행  ·  "+(options.startup.isEmpty()?"없음":options.startup),14,ACCENT));
        card.addView(button("연결할 때 실행할 앱 선택",()->{dialog.dismiss();chooseApp(1);}));
        if(!options.startup.isEmpty())card.addView(button("자동 실행 해제",()->{
            options.startup="";saveChoices();dialog.dismiss();appDock();
        }));
        card.addView(text("즐겨찾기",15,ACCENT));
        if(options.favorites.isEmpty())card.addView(text("아래에서 앱을 추가하면 여기서 바로 실행할 수 있습니다.",14,MUTED));
        for(String name:options.favorites){
            LinearLayout row=new LinearLayout(this);card.addView(row);
            row.addView(button(name,()->{dialog.dismiss();launch(name);}),new LinearLayout.LayoutParams(0,-2,1));
            row.addView(button("제거",()->{options.favorites.remove(name);saveChoices();dialog.dismiss();appDock();}));
        }
        card.addView(button("즐겨찾기 추가",()->{dialog.dismiss();chooseApp(2);}));
        card.addView(button("전체 앱에서 실행",()->{dialog.dismiss();chooseApp(0);}));
        showPanel(dialog);
    }
    private void chooseApp(int action){
        if(!sessionDisplayed)return;
        String[] titles={"앱 실행","연결 시 자동 실행","즐겨찾기 추가","게임 프로필에 앱 연결"};
        LinearLayout card=new LinearLayout(this);card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16),dp(6),dp(16),dp(4));
        EditText search=new EditText(this);search.setHint("패키지 이름 검색 또는 입력");search.setSingleLine(true);card.addView(search);
        TextView hint=text("갤럭시 앱 목록을 읽는 중…",13,MUTED);card.addView(hint);
        ListView list=new ListView(this);card.addView(list,new LinearLayout.LayoutParams(-1,0,1));
        ArrayAdapter<String> adapter=new ArrayAdapter<>(this,android.R.layout.simple_list_item_1,new ArrayList<>());
        list.setAdapter(adapter);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(titles[action]).setView(card)
                .setPositiveButton("입력값 사용",null).setNegativeButton("닫기",null).create();
        final List<String> all=new ArrayList<>();
        Runnable filter=()->{
            String term=search.getText().toString().trim().toLowerCase(Locale.ROOT);
            adapter.clear();for(String id:all)if(id.toLowerCase(Locale.ROOT).contains(term))adapter.add(id);
            hint.setText("검색 결과 "+adapter.getCount()+"개 · 앱 패키지를 직접 입력할 수도 있습니다");
        };
        search.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){}
            public void afterTextChanged(android.text.Editable s){filter.run();}
        });
        java.util.function.Consumer<String> accept=id->{
            if(!StreamOptions.packageName(id)){toast("올바른 앱 패키지 이름을 입력하세요");return;}
            try{
                if(action==1)options.startup=id;
                if(action==2)options.favorites.add(id);
                if(action==3){options.games.link(id);foregroundApp="";}
                saveChoices();dialog.dismiss();
                if(action==0)launch(id);else if(action==3)gameSettings();else appDock();
            }catch(IllegalArgumentException e){toast(e.getMessage());}
        };
        list.setOnItemClickListener((p,v,i,l)->accept.accept(adapter.getItem(i)));
        showPanel(dialog);
        dialog.getWindow().setLayout(Math.min(dp(560),getResources().getDisplayMetrics().widthPixels),Math.round(getResources().getDisplayMetrics().heightPixels*.84f));
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->accept.accept(search.getText().toString().trim()));
        session.applications(names->ui(()->{if(dialog.isShowing()){all.addAll(names);filter.run();}}));
    }
    private boolean syncActive(){
        return options.clipSync&&resumed&&hasWindowFocus()&&!dialogOpen&&!picker&&sessionDisplayed&&session!=null&&session.isReady();
    }
    private void watchClipboard(){
        ClipboardManager manager=(ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
        manager.removePrimaryClipChangedListener(copied);
        if(options.clipSync)manager.addPrimaryClipChangedListener(copied);
    }
    private void onCopied(){
        if(!syncActive())return;
        ClipboardManager manager=(ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
        ClipData data=manager.getPrimaryClip();
        if(data==null||data.getItemCount()!=1)return;
        PersistableBundle extras=data.getDescription().getExtras();
        boolean sensitive=extras!=null&&extras.getBoolean("android.content.extra.IS_SENSITIVE",false);
        CharSequence value=data.getItemAt(0).getText();
        if(value==null||value.length()>65535||sensitive)return;
        String text=value.toString();
        try{if(sync.send(text,false))send(ScrcpyWire.setClipboard(text,false));}
        catch(IllegalArgumentException size){toast(size.getMessage());}
    }
    private void stopManually(){
        manualStop=true;
        cancelReconnect();releaseInputs();
        if(session!=null)session.stop("사용자가 연결을 종료했습니다");
    }
    private void setFullScreen(boolean enabled){
        fullScreen=enabled;
        int show=enabled?View.GONE:View.VISIBLE;
        title.setVisibility(show);status.setVisibility(show);toolbarFrame.setVisibility(show);
        leaveFull.setVisibility(enabled?View.VISIBLE:View.GONE);
        if(enabled){revealControl();leaveFull.post(this::positionControl);}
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
        controllers.release();touches.clear();pad.release();main.removeCallbacks(endSwipe);mouseButtons=0;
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
        releaseInputs();bindKey=0;autoGame=false;options.game=!options.game;saveChoices();connectedStatus();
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
                toast("마우스 캡처가 승인되지 않았습니다. 마우스를 연결하고 시점 잠금을 다시 시도하세요");
        },600);
    }
    @Override public void onPointerCaptureChanged(boolean captured){
        super.onPointerCaptureChanged(captured);
        if(!captured){
            main.removeCallbacks(endSwipe);pad.stopLook();mouseEdges(0);
        }else if(!sessionDisplayed||!options.game||!gameProfile().look||dialogOpen||picker){
            texture.releasePointerCapture();
        }else toast("마우스 시점 켜짐 · "+shortcut(Hotkeys.UNLOCK)+" 해제");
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
            for(int h=0;h<e.getHistorySize();h++){
                pad.movement(padSource?e.getHistoricalAxisValue(MotionEvent.AXIS_RELATIVE_X,h):e.getHistoricalX(h),
                        padSource?e.getHistoricalAxisValue(MotionEvent.AXIS_RELATIVE_Y,h):e.getHistoricalY(h));
            }
            float dx=padSource?e.getAxisValue(MotionEvent.AXIS_RELATIVE_X):e.getX();
            float dy=padSource?e.getAxisValue(MotionEvent.AXIS_RELATIVE_Y):e.getY();
            pad.movement(dx,dy);pad.flush(gameProfile(),remoteWidth,remoteHeight);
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
        card.addView(button("앱 연결  ·  "+(p.app().isEmpty()?"없음":p.app()),()->{activeDialog.dismiss();chooseApp(3);}));
        if(!p.app().isEmpty())card.addView(button("앱 연결 해제",()->{options.games.link("");reopenGameSettings();}));
        LinearLayout files=new LinearLayout(this);card.addView(files);
        files.addView(button("프로필 내보내기",()->profileFile(true)),new LinearLayout.LayoutParams(0,-2,1));
        files.addView(button("가져오기",()->profileFile(false)),new LinearLayout.LayoutParams(0,-2,1));
        card.addView(button("게임 화면에서 키 위치 끌어 편집",()->{activeDialog.dismiss();setEditing(true);}));
        CheckBox overlay=checkBox("게임 화면에 키 표시",options.showMap);card.addView(overlay);
        overlay.setOnCheckedChangeListener((v,on)->{options.showMap=on;updateMap();});
        CheckBox game=checkBox("게임 매핑 사용 · "+shortcut(Hotkeys.GAME),options.game);card.addView(game);
        game.setOnCheckedChangeListener((v,on)->{autoGame=false;options.game=on;});
        CheckBox mouse=checkBox("왼쪽 클릭과 드래그를 터치로 전송",p.mouseTouch);card.addView(mouse);
        mouse.setOnCheckedChangeListener((v,on)->p.mouseTouch=on);
        CheckBox stick=checkBox("WASD 가상 조이스틱",p.stick);card.addView(stick);
        stick.setOnCheckedChangeListener((v,on)->{p.stick=on;if(on)game.setChecked(true);});
        card.addView(button("이동 중심 지정  ·  "+percent(p.anchorX,p.anchorY),()->{
            stick.setChecked(true);beginBinding(STICK_CENTER,"가상 조이스틱 중심");
        }));
        slider(card,"조이스틱 반경",p.radius,2,30,1,n->p.radius=n);
        CheckBox look=checkBox("마우스 시점 · 잠금 "+shortcut(Hotkeys.LOOK)+" / 해제 "+shortcut(Hotkeys.UNLOCK),p.look);card.addView(look);
        look.setOnCheckedChangeListener((v,on)->{p.look=on;if(on)game.setChecked(true);});
        card.addView(button("시점 중심 지정  ·  "+percent(p.lookX,p.lookY),()->{
            look.setChecked(true);beginBinding(LOOK_CENTER,"마우스 시점 중심");
        }));
        slider(card,"가로 감도",p.sensitivity,10,400,5,n->p.sensitivity=n);
        slider(card,"세로 감도",p.sensitivityY,10,400,5,n->p.sensitivityY=n);
        slider(card,"마우스 가속",p.acceleration,0,100,5,n->p.acceleration=n);
        CheckBox x=checkBox("좌우 반전",p.invertX),y=checkBox("상하 반전",p.invertY);card.addView(x);card.addView(y);
        x.setOnCheckedChangeListener((v,on)->p.invertX=on);y.setOnCheckedChangeListener((v,on)->p.invertY=on);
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
            dialogOpen=false;activeDialog=null;saveChoices();updateMap();texture.requestFocus();
            if(bindKey==0&&sessionDisplayed)connectedStatus();
        });
        dialog.setOnKeyListener((d,key,event)->{
            if(!listening[0]||event.getAction()!=KeyEvent.ACTION_DOWN)return false;
            if(key==KeyEvent.KEYCODE_ESCAPE||key==KeyEvent.KEYCODE_BACK){
                listening[0]=false;capture.setText("키 지정 시작");return true;
            }
            if(options.shortcuts.resolve(key,0)>=0){toast("앱 단축키와 겹칩니다. 키·연결 설정에서 변경하세요");return true;}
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
        bindKey=0;saveChoices();updateMap();status.setText("터치 위치 저장 완료 · "+percent(x,y));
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
    @Override public boolean dispatchGenericMotionEvent(MotionEvent event){
        if(canControl()&&controllers.motion(event))return true;
        return super.dispatchGenericMotionEvent(event);
    }
    private boolean canControl(){
        return forwardInput&&!editing&&!dialogOpen&&!picker&&session!=null&&session.isReady();
    }
    private void hotkey(int action){
        switch(action){
            case Hotkeys.GAME:toggleGame();break;
            case Hotkeys.LOOK:toggleLook();break;
            case Hotkeys.EXIT:exitDialog();break;
            case Hotkeys.UNLOCK:releaseInputs();break;
            case Hotkeys.FULL:setFullScreen(!fullScreen);break;
            case Hotkeys.OVERLAY:toggleOverlay();break;
            case Hotkeys.REFRESH:refreshVideo();break;
            case Hotkeys.DOCK:appDock();break;
            default:break;
        }
    }
    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int code=event.getKeyCode();
        if(editing&&code==KeyEvent.KEYCODE_ESCAPE){if(event.getAction()==KeyEvent.ACTION_UP)setEditing(false);return true;}
        if(canControl()&&event.getDeviceId()!=-1) {
            if(code==KeyEvent.KEYCODE_VOLUME_UP||code==KeyEvent.KEYCODE_VOLUME_DOWN||code==KeyEvent.KEYCODE_POWER) return super.dispatchKeyEvent(event);
            if(controllers.key(event))return true;
            if(event.getAction()==KeyEvent.ACTION_DOWN||event.getAction()==KeyEvent.ACTION_UP) {
                boolean down=event.getAction()==KeyEvent.ACTION_DOWN;
                if(bindKey!=0&&down&&(code==KeyEvent.KEYCODE_ESCAPE||code==KeyEvent.KEYCODE_BACK)){
                    bindKey=0;updateMap();connectedStatus();toast("위치 지정 취소");return true;
                }
                if(down&&event.getRepeatCount()==0){
                    int action=options.shortcuts.resolve(code,modifiers(event));
                    if(action==Hotkeys.UNLOCK&&!texture.hasPointerCapture())action=-1;
                    if(action>=0){hotkey(action);return true;}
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
        if(controllers!=null)controllers.release();forwardedKeys.clear();
        byte[] released=keyboard.release();if(usingHid)send(ScrcpyWire.keyboardReport(released));
        for(int key:sdkKeys)send(ScrcpyWire.key(KeyEvent.ACTION_UP,key,0,0));sdkKeys.clear();
        main.removeCallbacks(endSwipe);mouseEdges(0);pad.release();touches.release();
        if(texture!=null&&texture.hasPointerCapture())texture.releasePointerCapture();
    }
    @Override public void onWindowFocusChanged(boolean focused){
        super.onWindowFocusChanged(focused);
        if(!focused){releaseInputs();sync.pause();}
        else if(!busy){main.removeCallbacks(startAttached);main.postDelayed(startAttached,350);}
    }
    private Viewport viewport(){return new Viewport(viewer.getWidth(),viewer.getHeight(),remoteWidth,remoteHeight);}
    private void updateTransform() {
        updateMap();
        if(texture==null||texture.getWidth()==0||texture.getHeight()==0)return;
        Viewport fit=viewport();Matrix transform=new Matrix();
        transform.setScale(fit.width/texture.getWidth(),fit.height/texture.getHeight());transform.postTranslate(fit.left,fit.top);texture.setTransform(transform);
    }
    private boolean touch(MotionEvent e) {
        if(!canControl())return false;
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
        return canControl()&&pointer(e);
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
        if(!resumed||picker)return;
        boolean manual=clipboardUntil!=0&&SystemClock.elapsedRealtime()<=clipboardUntil;
        if(!manual){
            if(!syncActive()||!sync.receive(text))return;
        }else if(options.clipSync){sync.receive(text);sync.send(text,false);}
        clipboardUntil=0;
        if(text.isEmpty()){toast("갤럭시 클립보드가 비어 있습니다");return;}
        ((ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("Galaxy",text));
        if(manual)toast("태블릿 클립보드에 복사했습니다");
    }
    private void paste(boolean insert){
        ClipboardManager clipboard=(ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
        ClipData data=clipboard.getPrimaryClip();
        CharSequence value=data==null||data.getItemCount()==0?null:data.getItemAt(0).getText();
        if(value==null||value.length()==0){toast("태블릿 클립보드에 텍스트가 없습니다");return;}
        try{send(ScrcpyWire.setClipboard(value.toString(),insert));texture.requestFocus();}
        catch(IllegalArgumentException e){toast(e.getMessage());}
    }
    private void profileFile(boolean export){
        if(batchBusy){toast("전송이 끝난 후 다시 시도하세요");return;}
        if(activeDialog!=null)activeDialog.dismiss();
        Intent intent=new Intent(export?Intent.ACTION_CREATE_DOCUMENT:Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType(export?"text/plain":"*/*");
        if(export)intent.putExtra(Intent.EXTRA_TITLE,"DeXTablet-games.txt");
        startPicker(intent,export?EXPORT:IMPORT);
    }
    private void profileResult(Uri file,boolean export){
        int active=generation;
        String data=export?options.games.exportText():null;
        documents.execute(()->{
            try{
                if(export){
                    try(OutputStream output=getContentResolver().openOutputStream(file,"wt")){
                        if(output==null)throw new IOException("저장할 수 없습니다");
                        output.write(data.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    }
                    ui(()->toast("전체 게임 프로필을 내보냈습니다"));return;
                }
                ByteArrayOutputStream bytes=new ByteArrayOutputStream();
                try(InputStream input=getContentResolver().openInputStream(file)){
                    if(input==null)throw new IOException("파일을 열 수 없습니다");
                    byte[] block=new byte[8192];int len;
                    while((len=input.read(block))!=-1){
                        if(bytes.size()+len>GameProfiles.MAX_TEXT)throw new IOException("최대 2 MB까지 가져올 수 있습니다");
                        bytes.write(block,0,len);
                    }
                }
                GameProfiles games=GameProfiles.importText(bytes.toString("UTF-8"));
                ui(()->{
                    if(generation!=active||!sessionDisplayed||dialogOpen)return;
                    showPanel(new AlertDialog.Builder(this).setTitle("게임 프로필 가져오기")
                            .setMessage("현재 프로필 전체를 파일에 든 "+games.names().length+"개로 바꿀까요? 연결 앱과 키 위치도 바뀝니다.")
                            .setNegativeButton("취소",null).setPositiveButton("교체",(d,w)->{
                                if(generation!=active||!sessionDisplayed)return;
                                releaseInputs();games.aspect(remoteWidth,remoteHeight);options.games=games;
                                options.shortcuts.protectLegacy(games.mappedKeys());foregroundApp="";
                                saveChoices();updateMap();connectedStatus();toast("프로필을 가져왔습니다");
                            }).create());
                });
            }catch(Exception e){ui(()->toast("프로필 파일 처리 실패 · "+e.getMessage()));}
        });
    }
    private String incomingFolder;
    private TransferPlan scanning;
    private DragAndDropPermissions dropAccess;
    private void releaseDrop(){
        if(dropAccess!=null){dropAccess.release();dropAccess=null;}
    }
    private boolean dropFiles(View ignored,DragEvent event){
        switch(event.getAction()){
            case DragEvent.ACTION_DRAG_STARTED:
                return canControl()&&viewer.isShown()&&viewer.getWindowVisibility()==View.VISIBLE&&!batchBusy&&transfers==null&&event.getClipDescription()!=null;
            case DragEvent.ACTION_DRAG_ENTERED:
                status.setText("여기에 놓아 갤럭시로 파일 보내기");return true;
            case DragEvent.ACTION_DRAG_EXITED:case DragEvent.ACTION_DRAG_ENDED:
                if(sessionDisplayed&&!batchBusy)connectedStatus();
                return true;
            case DragEvent.ACTION_DROP:
                if(!canControl()||!viewer.isShown()||viewer.getWindowVisibility()!=View.VISIBLE||batchBusy||transfers!=null)return false;
                ArrayList<Uri> uris=new ArrayList<>();
                ClipData data=event.getClipData();
                if(data==null||data.getItemCount()>FolderPath.MAX_ENTRIES)return false;
                for(int i=0;i<data.getItemCount();i++){
                    Uri uri=data.getItemAt(i).getUri();
                    if(uri!=null&&"content".equals(uri.getScheme())&&!uris.contains(uri))uris.add(uri);
                }
                if(uris.isEmpty()){toast("파일 관리 앱에서 파일을 끌어 놓으세요");return false;}
                releaseDrop();dropAccess=requestDragAndDropPermissions(event);
                if(dropAccess==null){toast("파일을 읽을 수 없습니다. 파일 보내기를 사용하세요");return false;}
                transfers=new Transfers(session,UPLOAD,uris,null,new ArrayList<>());
                transfers.start(new TransferPlan(uris.size()));return true;
            default:return true;
        }
    }
    private void pickFolder(){
        if(batchBusy){toast("파일 전송 중입니다");return;}
        startPicker(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE),SEND_FOLDER);
    }
    private void folderResult(int request,Uri tree){
        DexSession owner=session;String remote=incomingFolder;
        TransferPlan scan=new TransferPlan(0);scanning=scan;
        FolderBatch batch=new FolderBatch(scan);
        batchBusy=true;transferButton.setEnabled(true);transferButton.setVisibility(View.VISIBLE);
        transferButton.setText("검색 취소");status.setText("하위 폴더와 파일을 확인하고 있습니다");
        java.util.function.Consumer<String> finish=error->ui(()->{
            if(session!=owner||scanning!=scan)return;
            scanning=null;batchBusy=false;transferButton.setEnabled(true);transferButton.setVisibility(View.GONE);
            if(scan.cancelled()||error!=null||batch.items.isEmpty()){
                String result=scan.cancelled()?"폴더 검색 취소":"폴더를 열 수 없습니다 · "+error;
                status.setText(result);toast(result);return;
            }
            ArrayList<String> names=new ArrayList<>();
            for(FolderBatch.Item item:batch.items)names.add(item.relative);
            transfers=new Transfers(owner,request,new ArrayList<>(),tree,names);transfers.folder=batch;
            transfers.start(new TransferPlan(names.size()));
        });
        if(request==GET_FOLDER)owner.scanFolder(batch,remote,tree,scan,finish);
        else documents.execute(()->{
            try{batch.upload(getContentResolver(),tree);finish.accept(null);}
            catch(Exception e){finish.accept(e.getMessage()==null?"폴더 읽기 실패":e.getMessage());}
        });
    }
    private void startPicker(Intent intent,int request){
        if(session==null||!session.isReady()||picker||batchBusy)return;
        if(transfers!=null&&request!=EXPORT&&request!=IMPORT&&request!=DOWNLOAD){
            toast("미완료 목록에서 다시 시도하거나 목록을 지운 뒤 새 전송을 시작하세요");return;
        }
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
        if(transfers!=null){toast("미완료 전송을 먼저 다시 시도하거나 목록을 지워 주세요");return;}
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
                    }).setNegativeButton("닫기",null).setPositiveButton("저장 위치",null)
                    .setNeutralButton(parent?"현재 폴더 받기":null,(d,w)->{
                        incomingFolder=path;startPicker(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE),GET_FOLDER);
                    }).create();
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
        if(request<UPLOAD||request>GET_FOLDER)return;
        picker=false;dialogOpen=false;
        if(session!=null&&retainedTexture==null)session.setVideoVisible(true);
        texture.requestFocus();scheduleResize();
        if(result!=RESULT_OK||data==null)return;
        Uri target=data.getData();
        if(session==null||pickerGeneration!=generation||!session.isReady()){
            if(request==DOWNLOAD&&target!=null)documents.execute(()->deleteCreatedDocument(target));
            toast("연결이 종료되어 전송을 취소했습니다");return;
        }
        if(request==IMPORT||request==EXPORT){
            if(target!=null&&"content".equals(target.getScheme()))profileResult(target,request==EXPORT);return;
        }
        if(request==SEND_FOLDER||request==GET_FOLDER){
            if(target!=null&&DocumentsContract.isTreeUri(target))folderResult(request,target);return;
        }
        if(transfers!=null&&request!=DOWNLOAD){toast("미완료 전송을 먼저 정리하세요");return;}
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
        if(scanning!=null){
            scanning.cancel();session.cancelTransfer();transferButton.setEnabled(false);status.setText("폴더 검색 취소 중");return;
        }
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
                    transfers=null;releaseDrop();transferButton.setVisibility(View.GONE);connectedStatus();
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
        FolderBatch folder;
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
                if(pending==0){transfers=null;releaseDrop();}
                status.setText(message);toast(message);return;
            }
            String label=(folder==null?"파일 ":"폴더·파일 ")+plan.position()+" / "+plan.total();
            status.setText(String.format(Locale.ROOT,"%s · 준비 중",label));
            AdbSync.Progress progress=progress(label,plan);
            documents.execute(()->{
                Uri created=request==DOWNLOAD?target:null;
                try{
                    if(!owner.isReady()||plan.cancelled())throw new IOException("전송 종료");
                    if(request==SEND_FOLDER){
                        FolderBatch.Item item=folder.items.get(position);
                        InputStream stream=item.directory?null:getContentResolver().openInputStream(item.uri);
                        if(!item.directory&&stream==null)throw new IOException("파일을 읽을 수 없습니다");
                        owner.uploadFolderItem(stream,folder,item,plan,progress,path->complete(path!=null,null));
                    }else if(request==UPLOAD){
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
                        if(request==GET_FOLDER){
                            FolderBatch.Item item=folder.items.get(position);
                            Uri doc=folder.create(getContentResolver(),item);
                            if(item.directory){complete(true,null);return;}
                            created=doc;path=item.remote;
                        }else if(request==TREE){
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
    @Override public void onBackPressed(){if(editing)setEditing(false);else if(bindKey!=0){bindKey=0;updateMap();connectedStatus();toast("위치 지정 취소");}else if(fullScreen)setFullScreen(false);else if(session!=null)exitDialog();else super.onBackPressed();}
    private void help(){new AlertDialog.Builder(this).setTitle("유선 연결 안내").setMessage(
            "1. 이 앱을 화면을 표시할 안드로이드 태블릿에 설치합니다. Android 9 이상, USB 호스트/OTG와 H.264 디코더가 필요합니다. 갤럭시에 앱을 설치할 필요는 없습니다.\n\n"
            +"2. DeX를 지원하는 갤럭시의 개발자 옵션에서 USB 디버깅을 켭니다. USB 데이터 케이블로 두 기기를 연결합니다. 태블릿 쪽 USB 환경설정에서 ‘이 기기’가 USB 제어 주체인지 확인합니다. 필요하면 태블릿 쪽 OTG 어댑터를 사용합니다.\n\n"
            +"3. 앱에서 갤럭시를 선택하고 시작합니다. 태블릿의 USB 접근과 갤럭시의 디버깅 연결을 각각 허용합니다.\n\n"
            +"4. 키보드 설정에서 갤럭시의 물리 키보드 언어를 한국어/영어로 설정합니다. 한/영 버튼, Shift+Space 또는 설정한 전환 키를 사용합니다. 물리 키보드 연결 실패를 감지하면 일반 키보드로 전환합니다.\n\n"
            +"5. 종료 버튼을 누른 뒤 케이블을 분리합니다. 기본 종료 메뉴는 Ctrl+Alt+Esc이며 키·연결 설정에서 바꿀 수 있습니다.\n\n"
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
        if((picker||keepAlive)&&session!=null){session.setVideoVisible(false);retainedTexture=value;return false;}
        if(session!=null)session.stop("태블릿 화면이 닫혀 연결을 종료합니다");if(surface!=null){surface.release();surface=null;}return true;
    }
    @Override protected void onResume(){
        super.onResume();resumed=true;
        if(session!=null&&!picker&&retainedTexture==null)session.setVideoVisible(true);
        if(sessionDisplayed&&options.background&&!keepAlive)updateBackground();
        if(!busy){main.removeCallbacks(tryReconnect);main.postDelayed(tryReconnect,500);
            main.removeCallbacks(startAttached);main.postDelayed(startAttached,500);}
        scheduleResize();
    }
    @Override protected void onPause(){resumed=false;clipboardUntil=0;sync.pause();releaseInputs();super.onPause();}
    @Override protected void onStop(){
        super.onStop();
        if(keepAlive&&session!=null){session.setVideoVisible(false);return;}
        if(!picker){
            manualStop=true;cancelReconnect();
            if(session!=null)session.stop("앱이 화면에서 닫혀 연결을 종료했습니다");
            else if(busy)idle("앱이 화면에서 닫혀 연결을 취소했습니다");
        }
    }
    @Override protected void onDestroy(){
        if(scanning!=null)scanning.cancel();releaseDrop();
        manualStop=true;endExtras();cancelReconnect();main.removeCallbacks(updateStats);main.removeCallbacks(fitDisplay);main.removeCallbacks(endSwipe);documents.shutdown();
        if(session!=null)session.close();
        if(surface!=null){surface.release();surface=null;}
        if(retainedTexture!=null){retainedTexture.release();retainedTexture=null;}
        unregisterReceiver(usbEvents);super.onDestroy();
    }
}
