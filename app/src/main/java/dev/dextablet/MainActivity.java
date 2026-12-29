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
import static dev.dextablet.ThemeKit.*;
import java.io.*;
import java.util.*;

public final class MainActivity extends Activity implements TextureView.SurfaceTextureListener {
    private static final String USB_PERMISSION="dev.dextablet.USB_PERMISSION";
    private static final int UPLOAD=40,DOWNLOAD=41,TREE=42,EXPORT=43,IMPORT=44,SEND_FOLDER=45,GET_FOLDER=46,BACKUP=47,RESTORE=48;
    private static final int BUTTON_CODE=10000;
    private UsbManager usbManager;
    private TabletCapabilities tabletCapabilities;
    private String compatibilityIssue;
    private final ArrayList<UsbDevice> devices=new ArrayList<>();
    private Spinner deviceChoice;
    private SetupPanel landing;
    private boolean usePrevious;
    private String failureNote;
    private boolean samsungWithoutAdb;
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
    private final ProfileChoice profileChoice=new ProfileChoice();
    private void acceptProfile(String key){profileKey=key;profileChoice.accept(key);}
    private final ReconnectPolicy retry=new ReconnectPolicy();
    private boolean ignoreBindingClick;
    private DeviceProfile options=new DeviceProfile();
    private LinearLayout root;
    private TextView title,hud;
    private View toolbarFrame;
    private Button leaveFull;
    private ControllerBridge controllers;
    private MappingOverlay mapping;
    private PerformanceGraph graph;
    private Button doneEditing;
    private boolean editing,keepAlive,manualStop,retriedHid,retriedCodec,startedApp;
    private final GameMode gameMode=new GameMode();
    private String foregroundApp="",battery="확인 중";
    private Tuning.Result measurement;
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
        if(fullScreen&&options.hideControl)leaveFull.setAlpha(options.opacity/100f);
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
            if(!resumed||picker){measurement=null;measureAt=0;pressure.reset();main.postDelayed(this,1000);return;}
            if(options.stats&&!editing){
                hud.setText(String.format(Locale.ROOT,"%s\n%d × %d · %s · 상한 %.1f Mbps%s\n%s",
                        session.performance(),remoteWidth,remoteHeight,codecName(),pendingConfig.bitRate/1e6,
                        options.game?" · "+options.games.name():"",batteryLabel()));
                graph.update(session.samples());
            }
            if(measureAt!=0&&now>=measureAt){
                measurement=measure();measureAt=0;
                if(!measurement.message.startsWith("활동 표본 부족")&&hasWindowFocus()&&!editing&&!batchBusy)toast(measurement.message);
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
            } else if(!busy){failureNote=null;scan();handleAttach(intent);}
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
        else if(!tabletCapabilities.available()&&!tabletCapabilities.hevcAvailable())compatibilityIssue="영상 디코더가 없습니다. H.264 또는 H.265를 지원하는 태블릿이 필요합니다";
        else if(!tabletCapabilities.available())options.hevc=true;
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
        if(ConnectionService.STOP.equals(intent.getAction())&&session!=null){
            if(dialogOpen){toast("열려 있는 메뉴를 닫고 종료를 선택하세요");return;}
            exitDialog();return;
        }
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
            deviceChoice.setSelection(i);acceptProfile(key);showChoices(saved);selected=device;adjustments=0;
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
        title=text("DeX Tablet",21,INK); icon(title,"brand",ACCENT,26); title.setTypeface(null,Typeface.BOLD); root.addView(title);
        status=text("갤럭시를 USB 데이터 케이블로 연결하세요",14,MUTED); root.addView(status);
        toolsBar=new LinearLayout(this); toolsBar.setOrientation(LinearLayout.HORIZONTAL);
        HorizontalScrollView toolsScroll=new HorizontalScrollView(this); toolsScroll.setHorizontalScrollBarEnabled(false); toolsScroll.addView(toolsBar); root.addView(toolsScroll);
        toolbarFrame=toolsScroll;toolbarFrame.setVisibility(View.GONE);
        setupToolbar();
        setTools(false);
        viewer=new FrameLayout(this); viewer.setBackgroundColor(BG);
        LinearLayout.LayoutParams vp=new LinearLayout.LayoutParams(-1,0,1); vp.topMargin=dp(10); root.addView(viewer,vp);
        texture=new TextureView(this); texture.setSurfaceTextureListener(this); texture.setFocusable(true); texture.setFocusableInTouchMode(true);
        viewer.addView(texture,new FrameLayout.LayoutParams(-1,-1));
        mapping=new MappingOverlay(this,this::bindingName);viewer.addView(mapping,new FrameLayout.LayoutParams(-1,-1));
        viewer.setOnDragListener(this::dropFiles);
        texture.setOnCapturedPointerListener((v,event)->capturedMouse(event));
        texture.setOnTouchListener((v,event)->touch(event)); texture.setOnGenericMotionListener((v,event)->mouse(event));
        viewer.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            updateTransform();updateAdvanced();positionControl();
            if(r-l!=or-ol||b-t!=ob-ot)scheduleResize();
        });
        screenLabel=text("휴대폰의 DeX 화면이 여기에 표시됩니다",17,MUTED); screenLabel.setGravity(Gravity.CENTER);
        viewer.addView(screenLabel,new FrameLayout.LayoutParams(-1,-1)); screenLabel.setClickable(false);screenLabel.setVisibility(View.GONE);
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
        transferButton=button("전송 관리",this::fileManager);
        transferButton.setVisibility(View.GONE);
        FrameLayout.LayoutParams progressParams=new FrameLayout.LayoutParams(-2,-2,Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL);
        progressParams.bottomMargin=dp(10);viewer.addView(transferButton,progressParams);
        buildSetup();
    }
    private void buildSetup(){
        landing=new SetupPanel(this,new SetupPanel.Actions(){
            public void mode(int id){options.mode=id;updateAdvanced();}
            public void quality(int id){
                if(id==DisplayProfile.CUSTOM){showAdvanced();return;}
                options.quality=id;
                updateAdvanced();
            }
            public void scan(){failureNote=null;MainActivity.this.scan();}
            public void connect(boolean previous){requestStart(previous);}
            public void settings(){connectionOptions();}
            public void help(){helpMenu();}
        });
        viewer.addView(landing,new FrameLayout.LayoutParams(-1,-1));
        setupPanel=landing;deviceChoice=landing.devices;refresh=landing.scan;connect=landing.connect;
        deviceChoice.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            public void onItemSelected(AdapterView<?> parent,View item,int index,long id){onDeviceChoice(index);updateAdvanced();}
            public void onNothingSelected(AdapterView<?> parent){}
        });
        viewer.post(this::updateAdvanced);
    }
    private String configLabel(DexSession.Config c){
        String size=c.mirror?"폰 비율 · 긴 변 최대 "+Math.max(c.width,c.height)+" px"
                :c.width+" × "+c.height+"  ·  "+c.dpi+" DPI";
        return size+"\n"+(c.hevc?"H.265":"H.264")+"  ·  최대 "+c.fps+" FPS  ·  "+
                String.format(Locale.KOREA,"%.1f Mbps",c.bitRate/1e6);
    }
    private String troubleshooting(String issue){
        if(issue==null)return "태블릿 USB 설정에서 제어 주체를 ‘이 기기’로 바꾸세요. 데이터 케이블과 갤럭시의 USB 디버깅도 확인하세요.";
        if(issue.contains("인터페이스"))return "갤럭시의 개발자 옵션에서 USB 디버깅을 켜고 잠금을 푼 뒤 다시 찾기를 누르세요.";
        if(issue.contains("디코")||issue.contains("FPS")||issue.contains("크기")||issue.contains("영상")||issue.contains("해상도"))
            return "고급 설정에서 H.265 우선을 바꿔 보거나 화면 품질을 가볍게로 낮추세요.";
        if(issue.contains("호스트")||issue.contains("OTG"))return "태블릿의 OTG 설정을 확인하세요. USB 호스트 기능이 필요한 앱입니다.";
        if(issue.contains("권한")||issue.contains("허용")||issue.contains("인증")||issue.contains("디버깅"))
            return "폰 잠금을 해제한 뒤 태블릿의 USB 접근 요청과 갤럭시의 USB 디버깅 요청을 각각 허용하세요.";
        if(issue.contains("보조화면")||issue.contains("가상화면"))return "폰의 보조 디스플레이 설정을 확인하고 다른 실행 방식을 선택하세요.";
        if(issue.contains("USB")||issue.contains("케이블"))return "허브를 분리하고 데이터 케이블로 직접 연결한 뒤 USB 제어 주체를 확인하세요.";
        return "연결 안내에서 진단 기록을 확인하고 다시 시작하세요.";
    }
    private void showStage(int done,String message){
        if(landing!=null&&!sessionDisplayed)landing.step(done);
        if(busy&&!sessionDisplayed){
            String[] names={"USB 감지","접근 허용","폰 인증","화면 준비"};
            StringBuilder stages=new StringBuilder();
            for(int i=0;i<4;i++){
                if(i>0)stages.append("   ›   ");
                stages.append(i<done?"✓ ":i==done?"● ":"").append(names[i]);
            }
            screenLabel.setText(stages+"\n\n"+message);
        }
        status.setText(message);
    }
    private void scan(){
        if(busy)return;
        int previous=deviceChoice.getSelectedItemPosition();
        String path=previous>=0&&previous<devices.size()?devices.get(previous).getDeviceName():null;
        devices.clear();samsungWithoutAdb=false;
        if(compatibilityIssue==null){
            for(UsbDevice d:usbManager.getDeviceList().values()){
                if(d.getVendorId()!=0x04e8)continue;
                if(UsbTransport.find(d)!=null)devices.add(d);else samsungWithoutAdb=true;
            }
        }
        devices.sort(Comparator.comparing(UsbDevice::getDeviceName));
        ArrayList<String> labels=new ArrayList<>();
        for(int i=0;i<devices.size();i++){
            UsbDevice d=devices.get(i);labels.add((i+1)+". "+deviceName(d));
        }
        deviceChoice.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,labels));
        for(int i=0;i<devices.size();i++)if(devices.get(i).getDeviceName().equals(path))deviceChoice.setSelection(i);
        onDeviceChoice(deviceChoice.getSelectedItemPosition());
        updateAdvanced();
        status.setText(compatibilityIssue!=null?"지원 확인 필요":devices.isEmpty()?"USB 연결 대기":"연결 준비 완료");
    }
    private String deviceName(UsbDevice d){return d.getProductName()==null?"Samsung Galaxy":d.getProductName();}
    private void updateAdvanced(){
        if(landing==null||busy)return;
        int i=deviceChoice.getSelectedItemPosition();
        UsbDevice d=i>=0&&i<devices.size()?devices.get(i):null;
        boolean permission=d!=null&&usbManager.hasPermission(d);
        boolean saved=permission&&DeviceProfile.exists(this,DeviceProfile.key(d));
        String estimate="화면 크기 확인 중";boolean valid=false;
        if(viewer.getWidth()>0&&viewer.getHeight()>0){
            try{
                DexSession.Config c=options.config(viewer.getWidth(),estimatedHeight(),tabletCapabilities,maxRefresh(),options.hevc);
                estimate=configLabel(c);valid=true;
            }catch(IllegalArgumentException ex){estimate=ex.getMessage();}
        }
        landing.display(options,estimate,valid);
        String issue=compatibilityIssue!=null?compatibilityIssue:
                d==null&&samsungWithoutAdb?"삼성 USB 기기에 디버깅 인터페이스가 없습니다":failureNote;
        String advice=issue!=null?troubleshooting(issue):d==null?troubleshooting(null):"갤럭시 잠금을 해제하고 폰에 나타나는 USB 디버깅 요청을 허용하세요.";
        landing.detected(d==null?null:deviceName(d),permission,saved,issue,advice,valid);
        if(retry.waiting()){landing.last.setText("자동 재연결 중단");landing.last.setVisibility(View.VISIBLE);landing.last.setEnabled(true);}
        else landing.last.setText("마지막 설정으로 바로 시작");
    }
    private int estimatedHeight(){
        int h=viewer.getHeight();
        if(toolbarFrame.getVisibility()==View.GONE&&!sessionDisplayed){
            toolbarFrame.measure(View.MeasureSpec.makeMeasureSpec(viewer.getWidth(),View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED));
            h=Math.max(1,h-toolbarFrame.getMeasuredHeight());
        }
        return h;
    }
    private void showChoices(DeviceProfile next){options=next;updateAdvanced();}
    private void helpMenu(){
        showPanel(new AlertDialog.Builder(this).setTitle("연결 도움말")
            .setItems(new String[]{"연결 방법과 지원 범위","마지막 연결 진단 보기","전체 설정 백업 및 복원"},(d,i)->{
                if(i==0)help();else if(i==2)backupMenu();else{
                    String report=session==null?lastReport:session.diagnosticReport();
                    showPanel(new AlertDialog.Builder(this).setTitle("연결 진단").setMessage(report)
                            .setPositiveButton("복사",(a,w)->{
                                ((ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("DeX Tablet",report));
                                toast("연결 진단을 복사했습니다");
                            }).setNegativeButton("닫기",null).create());
                }
            }).setNegativeButton("닫기",null).create());
    }
    private CheckBox checkBox(String name,boolean checked) {
        CheckBox view=new CheckBox(this);view.setText(name);view.setTextColor(INK);view.setChecked(checked);view.setMinHeight(dp(46));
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
        boolean mirror=options.mode==2;
        card.addView(text(mirror?"폰 화면 비율을 유지합니다. 긴 변의 상한만 짝수로 지정하세요.":"가로·세로는 짝수로 입력하세요. 실제 FPS는 갤럭시 화면과 디코더, 앱에 따라 달라집니다.",14,MUTED));
        EditText w=number(card,mirror?"긴 변 최대 px · 240~4096":"가로 px · 240~4096",mirror?options.mirrorEdge:options.width);
        EditText h=mirror?null:number(card,"세로 px · 240~4096",options.height);
        EditText dpi=mirror?null:number(card,"DPI · 100~640",options.dpi);
        card.addView(text("최대 FPS",13,MUTED));
        Spinner rate=spinner(new String[]{"30 FPS","60 FPS","90 FPS","120 FPS"});
        for(int i=0;i<DeviceProfile.RATES.length;i++)if(DeviceProfile.RATES[i]==options.fps)rate.setSelection(i);
        card.addView(rate);
        EditText bitrate=number(card,"비트레이트 · 1~100 Mbps",options.mbps);
        CheckBox fit=checkBox("사용자 지정도 화면 비율에 맞춤 · 긴 변을 상한으로 사용",options.customResize);
        if(options.mode==0)card.addView(fit);
        TextView error=text("",14,0xffffad9c);card.addView(error);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("화면 품질 직접 설정").setView(scroll)
                .setNegativeButton("취소",null).setPositiveButton("직접 설정 적용",null).create();
        showPanel(dialog);sizePanel(dialog,490,0);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            try{
                DisplayProfile.DecoderSupport decoder=options.hevc?
                        DisplayProfile.prefer(tabletCapabilities.codec(true),tabletCapabilities):tabletCapabilities;
                int fps=DeviceProfile.RATES[rate.getSelectedItemPosition()],mbps=value(bitrate);
                if(mirror){
                    DisplayProfile.mirror(value(w),fps,mbps,decoder);
                    options.mirrorEdge=value(w);
                }else{
                    DisplayProfile d=DisplayProfile.custom(value(w),value(h),value(dpi),fps,mbps,decoder);
                    options.width=d.width;options.height=d.height;options.dpi=d.dpi;
                    if(options.mode==0){
                        options.customResize=fit.isChecked();
                        if(options.customResize)options.resize=true;
                    }
                }
                options.fps=fps;options.mbps=mbps;
                options.quality=DisplayProfile.CUSTOM;updateAdvanced();dialog.dismiss();
            }catch(IllegalArgumentException e){error.setText(e.getMessage());scroll.post(()->scroll.fullScroll(View.FOCUS_DOWN));}
        });
    }
    private void saveChoices(){
        if(!sessionDisplayed||!profileChoice.accepted(profileKey)||editing||editSnapshot!=null)return;
        boolean current=options.game;
        if(gameMode.automatic())options.game=false;
        try{options.save(this,profileKey);}finally{options.game=current;}
    }
    private void onDeviceChoice(int index){
        if(busy||retry.waiting()||index<0||index>=devices.size())return;
        UsbDevice phone=devices.get(index);
        String key=usbManager.hasPermission(phone)?DeviceProfile.key(phone):null;
        if(profileChoice.accepted(key))return;
        if(profileKey!=null||key!=null){
            DeviceProfile saved=DeviceProfile.load(this,key);
            showChoices(saved==null?new DeviceProfile():saved);
        }
        acceptProfile(key);
    }
    private void cancelReconnect(){
        retry.cancel();autoAttempt=false;main.removeCallbacks(tryReconnect);quickStart.cancel();main.removeCallbacks(startAttached);
        reduced=null;restoreFull=false;restoreMute=false;
    }
    private void reconnect(){
        if(!retry.waiting()||!resumed||busy||picker||isFinishing()||isDestroyed())return;
        if(dialogOpen){main.postDelayed(tryReconnect,1000);return;}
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
        if(!retry.beginAttempt()){cancelReconnect();updateAdvanced();status.setText("자동 재연결 중단 · 수동으로 다시 시작하세요");return;}
        selected=found;autoAttempt=true;requestPermission();
    }
    private void requestStart(boolean previous) {
        if(previous&&retry.waiting()){cancelReconnect();scan();status.setText("자동 재연결을 중단했습니다");return;}
        if(busy||dialogOpen||picker||devices.isEmpty()||compatibilityIssue!=null)return;
        int index=deviceChoice.getSelectedItemPosition();if(index<0||index>=devices.size())return;
        if(retry.waiting()&&(!usbManager.hasPermission(devices.get(index))||!retry.matches(DeviceProfile.key(devices.get(index))))){
            cancelReconnect();onDeviceChoice(index);
        }
        cancelReconnect();adjustments=0;usePrevious=previous;selected=devices.get(index);
        requestPermission();
    }
    private void permissionReady(){
        if(!busy||session!=null||selected==null)return;
        showStage(2,"갤럭시의 USB 디버깅 요청을 확인하세요");
        resolveProfile(DeviceProfile.key(selected));
    }
    private void resolveProfile(String key){
        if(autoAttempt&&!retry.matches(key)){
            cancelReconnect();acceptProfile(null);showChoices(new DeviceProfile());
            idle("다른 갤럭시입니다. 직접 선택하여 연결하세요");return;
        }
        boolean fresh=key!=null&&!profileChoice.accepted(key);
        DeviceProfile saved=DeviceProfile.load(this,key);
        if(usePrevious){
            usePrevious=false;
            if(saved==null){idle("저장된 설정이 없습니다. 화면 품질을 선택하고 시작하세요");return;}
            showChoices(saved);
        } else if(autoAttempt){
            if(saved==null||!saved.reconnect){cancelReconnect();idle("다시 연결할 설정이 없습니다");return;}
            showChoices(saved);
        } else if(profileChoice.needsChoice(key,saved!=null)){
            activeDialog=new AlertDialog.Builder(this).setTitle("저장한 기기 설정")
                .setMessage("이 갤럭시에서 마지막으로 사용한 설정을 불러올까요?")
                .setPositiveButton("불러오기",(d,w)->{if(busy){acceptProfile(key);showChoices(saved);configureSession();}})
                .setNegativeButton("현재 설정 사용",(d,w)->{if(busy){
                    acceptProfile(key);options.retainPersonalSettings(saved);configureSession();
                }})
                .setOnCancelListener(d->{acceptProfile(null);showChoices(saved);idle("기존 설정을 유지하고 연결을 취소했습니다");}).show();
            return;
        } else if(fresh){
            options.games=new GameProfiles();options.game=false;
        }
        acceptProfile(key);configureSession();
    }
    private void configureSession(){
        if(!busy||selected==null||session!=null)return;
        manualStop=retriedHid=retriedCodec=startedApp=false;rateChanges=0;
        try{
            pendingConfig=options.config(viewer.getWidth(),estimatedHeight(),tabletCapabilities,maxRefresh(),options.hevc);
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
        busy=true;failureNote=null;connect.setEnabled(false);refresh.setEnabled(false);landing.last.setEnabled(false);
        setupPanel.setVisibility(View.GONE);screenLabel.setVisibility(View.VISIBLE);
        showStage(1,"태블릿의 USB 접근 허용을 확인하세요");
        if(usbManager.hasPermission(selected)) { permissionReady();return; }
        Intent intent=new Intent(USB_PERMISSION).setPackage(getPackageName());
        PendingIntent pi=PendingIntent.getBroadcast(this,0,intent,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_MUTABLE);
        try{usbManager.requestPermission(selected,pi);}catch(RuntimeException e){cancelReconnect();idle("USB 허용 요청 실패: "+e.getMessage());}
    }
    private void openSession() {
        if(!busy||session!=null||selected==null||pendingConfig==null)return;
        activeDialog=null;
        if(surface==null||!surface.isValid()) { idle("화면 준비가 완료되지 않았습니다. 다시 시작하세요");return; }
        codecIssue=false;sessionDisplayed=false;setupToolbar();setTools(false);toolbarFrame.setVisibility(View.VISIBLE);
        setupPanel.setVisibility(View.GONE);screenLabel.setVisibility(View.VISIBLE);showStage(2,"DeX 화면 준비 중…");
        usingHid=pendingConfig.hid; muted=false; keyboard.release();sdkKeys.clear();stop.setEnabled(true);
        lastResizeW=lastResizeH=0;pressure.reset();foregroundApp="";measurement=null;battery="확인 중";
        final int active=++generation;
        DexSession created=new DexSession(this,selected,pendingConfig,surface,new DexSession.Listener() {
            private void update(Runnable r){ui(()->{if(active==generation)r.run();});}
            public void status(String message){update(()->showStage(message.startsWith("USB 연결 중")?2:3,message));}
            public void ready(){update(()->{
                if(session==null||!session.isReady())return;
                showStage(3,"첫 화면 수신 대기 중");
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
                if(sessionDisplayed&&session!=null)resetMeasurement();
                if(sessionDisplayed&&!batchBusy)connectedStatus();
            });}
            public void firstFrame(){update(()->{
                if(session==null||!session.isReady()||sessionDisplayed)return;
                landing.step(4);screenLabel.setVisibility(View.GONE);sessionDisplayed=true;setupToolbar();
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
        transfers=null;finishFileDialog();transferButton.setVisibility(View.GONE);chosen.clear();downloadPaths.clear();selectedSizes.clear();
        if(fullScreen)setFullScreen(false);
        requestRate(0);refreshStats();toolbarFrame.setVisibility(View.GONE);
        setTools(false);setupPanel.setVisibility(View.VISIBLE);screenLabel.setVisibility(View.GONE);
        usePrevious=false;failureNote=message!=null&&!message.startsWith("사용자가")&&!message.contains("취소")?message:null;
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
        updateToolbarLabels();status.setText(String.format(Locale.ROOT,"USB 연결됨 · %d × %d · 최대 %d FPS%s%s",remoteWidth,remoteHeight,pendingConfig.fps,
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
        int fps=target==null?AdaptiveQuality.supportedFps(pendingConfig.fps,remoteWidth,remoteHeight,support):pendingConfig.fps;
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
        if(editSnapshot!=null){
            options.games.restore(editSnapshot.games);options.game=editSnapshot.game;options.showMap=editSnapshot.showMap;
            gameMode.restore(editSnapshot.previousOwner);
        }
        if(gameMode.automatic()){options.game=false;gameMode.manual();}
        editSnapshot=null;undoSnapshot=null;bindKey=0;dockApps.clear();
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
    private String codecName(){return pendingConfig.hevc?"H.265":"H.264";}
    private String batteryLabel(){
        BatteryManager manager=getSystemService(BatteryManager.class);
        int level=manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
        int state=manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_STATUS);
        return "폰 "+battery+"  /  태블릿 "+PhoneInfo.battery(level,100,state);
    }
    private void resetMeasurement(){
        measurement=null;session.restartSampling();pressure.reset();
        measureAt=options.autoMeasure?SystemClock.elapsedRealtime()+15500:0;
    }
    private Tuning.Result measure(){
        return Tuning.measure(session.samples(),pendingConfig.fps,Math.max(remoteWidth,remoteHeight),options.floor);
    }
    private DexSession.Config recommendation(Tuning.Result result){
        if(!result.actionable()||pendingConfig.overlay)return null;
        DexSession.Config c=new DexSession.Config();
        c.hevc=!result.compatibility&&pendingConfig.hevc;
        DisplayProfile.DecoderSupport support=tabletCapabilities.codec(c.hevc);
        c.width=remoteWidth;c.height=remoteHeight;c.fps=result.fps;
        if(result.edge<Math.max(remoteWidth,remoteHeight)){
            int[] fit=DisplayProfile.fit(remoteWidth,remoteHeight,result.edge,c.fps,pendingConfig.decoder,support);
            if(fit==null||Math.max(fit[0],fit[1])<options.floor)return null;
            c.width=fit[0];c.height=fit[1];
        }
        if(support.decoder(c.width,c.height,c.fps)==null)
            c.fps=AdaptiveQuality.supportedFps(c.fps,c.width,c.height,support);
        c.edgeLimit=Math.max(c.width,c.height);
        c.dpi=Math.max(100,Math.min(640,pendingConfig.dpi*c.edgeLimit/Math.max(remoteWidth,remoteHeight)));
        c.decoder=support.decoder(c.width,c.height,c.fps);
        if(c.decoder==null||c.width>4096||c.height>4096||Math.min(c.width,c.height)<240||((c.width|c.height)&1)!=0)return null;
        c.bitRate=Math.max(1,Math.round(pendingConfig.bitRate/1000000f))*1000000;
        c.lowLatency=result.compatibility||pendingConfig.lowLatency;
        c.flex=pendingConfig.flex;c.mirror=pendingConfig.mirror;c.hid=usingHid;c.controller=pendingConfig.controller;
        c.audio=pendingConfig.audio;
        return c;
    }
    private void applyRecommendation(DexSession.Config c){
        if(session==null||!session.isReady()||batchBusy||transfers!=null||picker||editing||reduced!=null||profileKey==null){
            toast("전송이 끝나고 기기가 확인되면 다시 시도하세요");return;
        }
        options.quality=DisplayProfile.CUSTOM;
        if(c.mirror)options.mirrorEdge=Math.max(c.width,c.height);
        else{options.width=c.width;options.height=c.height;options.dpi=c.dpi;}
        options.fps=c.fps;options.mbps=c.bitRate/1000000;options.hevc=c.hevc;options.lowLatency=c.lowLatency;
        if(!c.mirror){options.customResize=c.flex;options.resize=c.flex;}
        showChoices(options);saveChoices();
        reduced=c;restoreFull=fullScreen;restoreMute=muted;
        releaseInputs();forwardInput=false;setTools(false);stop.setEnabled(true);
        session.stop("추천 설정으로 다시 연결합니다");
    }
    private void performanceMenu(){
        Tuning.Result result=measurement!=null?measurement:measure();
        String score=measureAt!=0?"측정 중 · 창을 움직이거나 영상을 재생하세요.":result.message;
        DexSession.Config suggested=measureAt==0?recommendation(result):null;
        String note=suggested==null?"":"\n\n추천 적용 시 "+configLabel(suggested)+"로 다시 연결합니다. 창 위치가 달라질 수 있습니다.";
        AlertDialog.Builder builder=new AlertDialog.Builder(this).setTitle("성능과 배터리")
            .setMessage(configLabel(pendingConfig)+"\n표시 "+remoteWidth+" × "+remoteHeight+"\n"
                    +session.performance()+"\n"+batteryLabel()+"\n\n"+score+note+"\n\n간격과 디코딩은 최근 표본의 95백분위(ms)입니다.")
            .setPositiveButton(options.stats?"그래프 끄기":"그래프 켜기",(d,w)->{
                options.stats=!options.stats;saveChoices();refreshStats();setupToolbar();
            }).setNeutralButton("15초 재측정",(d,w)->{
                session.restartSampling();measurement=null;measureAt=SystemClock.elapsedRealtime()+15500;
                toast("15초간 화면을 움직인 뒤 성능에서 결과를 확인하세요");
            });
        if(suggested!=null&&profileKey!=null&&transfers==null&&!batchBusy)
            builder.setNegativeButton("추천 적용",(d,w)->applyRecommendation(suggested));
        else builder.setNegativeButton("닫기",null);
        showPanel(builder.create());
    }
    private void showPanel(AlertDialog dialog){
        releaseInputs();dialogOpen=true;activeDialog=dialog;
        dialog.setOnDismissListener(d->{
            if(activeDialog==dialog){dialogOpen=false;activeDialog=null;if(sessionDisplayed)texture.requestFocus();}
        });
        dialog.show();
        if(dialog.getWindow()!=null)dialog.getWindow().setBackgroundDrawable(round(PANEL,18));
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
        main.removeCallbacks(dimButton);leaveFull.setAlpha(options.hideControl?1f:options.opacity/100f);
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
    private String toolLabel(ToolLayout item){
        switch(item){
            case FULL:return fullScreen?"일반 화면":"전체 화면";
            case STATS:return options.stats?"성능 · 표시 중":"성능";
            case FILES:return batchBusy||transfers!=null?"전송 관리":"파일 전송";
            case PLAY:return "게임 모드 · "+(options.game?"켬":"끔");
            case MAP:return "키 위치 · "+(options.showMap&&options.game?"표시":"숨김");
            case SOUND:return !pendingAudio()?"소리 설정":muted?"소리 켜기":"소리 끄기";
            default:return item.label;
        }
    }
    private boolean pendingAudio(){return pendingConfig!=null&&pendingConfig.audio;}
    private void runTool(ToolLayout item){
        if(!sessionDisplayed||session==null||!session.isReady())return;
        if(editing)setEditing(false);
        switch(item){
            case FULL:setFullScreen(!fullScreen);break;
            case DOCK:appDock();break;
            case BACK:tapKey(KeyEvent.KEYCODE_BACK);break;
            case HOME:tapKey(KeyEvent.KEYCODE_HOME);break;
            case RECENT:tapKey(KeyEvent.KEYCODE_APP_SWITCH);break;
            case PHONE:screenPower();break;
            case STATS:performanceMenu();break;
            case REFRESH:refreshVideo();break;
            case GAME:gameSettings();break;
            case PLAY:toggleGame();break;
            case MAP:if(!options.game)toast("게임 모드를 먼저 켜세요");else toggleOverlay();break;
            case LOOK:toggleLook();break;
            case LANG:tapKey(KeyEvent.KEYCODE_LANGUAGE_SWITCH);break;
            case KEYS:send(new byte[]{15});break;
            case FILES:fileManager();break;
            case CLIP:clipboardMenu();break;
            case SOUND:
                if(!pendingAudio()){toast("고급 설정에서 소리를 선택한 뒤 다시 연결하세요");connectionOptions();return;}
                muted=!muted;session.mute(muted);updateToolbarLabels();
                toast(muted?"태블릿 소리 꺼짐":"태블릿 소리 켜짐");break;
            case SETTINGS:connectionOptions();break;
        }
    }
    private void updateToolbarLabels(){
        if(toolsBar==null)return;
        for(int i=0;i<toolsBar.getChildCount();i++){
            Button b=(Button)toolsBar.getChildAt(i);
            if(b.getTag() instanceof ToolLayout){
                ToolLayout item=(ToolLayout)b.getTag();
                b.setText(toolLabel(item));
            }
        }
    }
    private void addToolbar(Button b){
        b.setTextSize(13);b.setSingleLine(true);
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-2,dp(48));
        p.setMarginEnd(dp(5));toolsBar.addView(b,p);
    }
    private void setupToolbar(){
        toolsBar.removeAllViews();
        for(ToolLayout item:options.pinned){
            Button b=button(toolLabel(item),()->runTool(item));b.setTag(item);
            icon(b,item.icon,ACCENT,18);addToolbar(b);
        }
        Button more=button("더보기",this::quickTools);icon(more,"more",ACCENT,18);addToolbar(more);
        stop=button("연결 종료",this::exitDialog);
        icon(stop,"end",DANGER,19);paint(stop,0xff382632,DANGER,0);addToolbar(stop);
        stop.setVisibility(sessionDisplayed?View.GONE:View.VISIBLE);
        if(!sessionDisplayed)for(int i=0;i<toolsBar.getChildCount()-1;i++)toolsBar.getChildAt(i).setVisibility(View.GONE);
    }
    private void toolGroup(LinearLayout panel,String title,Collection<ToolLayout> group,AlertDialog dialog){
        if(group.isEmpty())return;
        TextView label=text(title,14,ACCENT);label.setPadding(dp(3),dp(11),0,dp(4));panel.addView(label);
        int cols=root.getWidth()<dp(500)?2:3;
        LinearLayout row=null;int index=0;
        for(ToolLayout item:group){
            if(index++%cols==0){row=new LinearLayout(this);panel.addView(row);}
            Button b=button(toolLabel(item),()->{dialog.dismiss();main.post(()->runTool(item));});
            icon(b,item.icon,ACCENT,17);b.setTextSize(13);
            LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,-2,1);
            p.setMargins(dp(2),dp(2),dp(2),dp(2));row.addView(b,p);
        }
        while(index++%cols!=0)row.addView(new Space(this),new LinearLayout.LayoutParams(0,0,1));
    }
    private void quickTools(){
        if(!sessionDisplayed)return;
        if(editing)setEditing(false);
        LinearLayout panel=column();panel.setPadding(dp(16),0,dp(16),dp(8));
        ScrollView scroll=new ScrollView(this);scroll.addView(panel);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("빠른 도구").setView(scroll)
                .setNeutralButton("배치 변경",(d,w)->main.post(this::customizeTools))
                .setNegativeButton("닫기",null).setPositiveButton("연결 종료",(d,w)->main.post(()->{if(sessionDisplayed)exitDialog();})).create();
        List<ToolLayout> pinned=Arrays.asList(options.pinned);
        if(fullScreen)toolGroup(panel,"자주 사용",pinned,dialog);
        String[] titles={"화면과 탐색","게임과 입력","공유와 설정"};
        for(int i=0;i<titles.length;i++){
            ArrayList<ToolLayout> group=new ArrayList<>();
            for(ToolLayout item:ToolLayout.values())if(item.group==i&&(!fullScreen||!pinned.contains(item)))group.add(item);
            toolGroup(panel,titles[i],group,dialog);
        }
        showPanel(dialog);sizePanel(dialog,610,650);dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(DANGER);
    }
    private void customizeTools(){
        if(!sessionDisplayed)return;
        ToolLayout[] choice=options.pinned.clone();
        String[] names=new String[ToolLayout.values().length];
        for(ToolLayout item:ToolLayout.values())names[item.ordinal()]=item.label;
        LinearLayout list=column();list.setPadding(dp(20),dp(6),dp(20),0);
        list.addView(text("일반 도구 모음과 전체 화면에 공통으로 표시할 6개를 고르세요. 이미 선택한 도구는 두 위치를 맞바꿉니다.",14,MUTED));
        Button[] rows=new Button[choice.length];
        Runnable render=()->{
            for(int i=0;i<rows.length;i++){
                rows[i].setText((i+1)+"    "+choice[i].label);icon(rows[i],choice[i].icon,ACCENT,19);
                rows[i].setGravity(Gravity.CENTER_VERTICAL|Gravity.START);
            }
        };
        for(int i=0;i<rows.length;i++){
            int slot=i;
            rows[i]=button("",()->subDialog=new AlertDialog.Builder(this).setTitle((slot+1)+"번 도구")
                    .setSingleChoiceItems(names,choice[slot].ordinal(),(d,id)->{
                        ToolLayout item=ToolLayout.values()[id];
                        int old=Arrays.asList(choice).indexOf(item);
                        if(old>=0)choice[old]=choice[slot];
                        choice[slot]=item;render.run();d.dismiss();
                    }).setNegativeButton("취소",null).show());
            LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2);params.topMargin=dp(5);list.addView(rows[i],params);
        }
        render.run();
        ScrollView scroll=new ScrollView(this);scroll.addView(list);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("빠른 도구 배치").setView(scroll)
            .setNegativeButton("취소",null).setNeutralButton("기본 배치",null)
            .setPositiveButton("저장",(d,w)->{options.pinned=choice;setupToolbar();saveChoices();}).create();
        showPanel(dialog);sizePanel(dialog,480,0);
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v->{
            System.arraycopy(ToolLayout.defaults(),0,choice,0,choice.length);render.run();
        });
    }
    private void connectionOptions(){
        LinearLayout video=column(),input=column(),link=column();
        video.addView(text("영상과 소리",16,ACCENT));
        if(sessionDisplayed)video.addView(text("영상 형식·소리·키보드·크기 변경은 다음 연결부터 적용됩니다.",13,MUTED));
        CheckBox hevc=checkBox("H.265 우선 · 미지원 시 H.264",options.hevc);
        CheckBox low=checkBox("저지연 디코딩",options.lowLatency);
        CheckBox audio=checkBox("태블릿에서 갤럭시 소리 재생",options.audio);
        CheckBox resize=checkBox("창 크기에 맞춰 해상도 변경",options.resize);
        CheckBox adaptive=checkBox("영상 지연 시 품질 자동 조절",options.adaptive);
        CheckBox measure=checkBox("연결 후 15초간 성능 측정과 설정 추천",options.autoMeasure);
        CheckBox stats=checkBox("성능 수치와 그래프 표시",options.stats);
        video.addView(hevc);video.addView(low);video.addView(audio);
        if(options.mode==0)video.addView(resize);
        video.addView(adaptive);
        video.addView(text("자동 조절 시 긴 변 하한 · 디코더와 화면이 지원하는 범위 내에서 적용",13,MUTED));
        int[] limits={960,1280,1600,1920};
        Spinner floor=spinner(new String[]{"960 px","1280 px","1600 px","1920 px"});
        for(int i=0;i<limits.length;i++)if(limits[i]==options.floor)floor.setSelection(i);
        video.addView(floor);video.addView(measure);video.addView(stats);
        input.addView(text("키보드와 게임",16,ACCENT));
        CheckBox hid=checkBox("물리 키보드로 입력 · UHID",options.hid);
        CheckBox controller=checkBox("USB·블루투스 게임패드 전달 · UHID",options.controller);
        CheckBox auto=checkBox("연결한 앱에 맞춰 게임 프로필 자동 전환",options.autoProfile);
        input.addView(hid);input.addView(controller);input.addView(auto);
        input.addView(button("앱 단축키 설정",this::hotkeyMenu));
        input.addView(text("전체 화면 손잡이",16,ACCENT));
        CheckBox hide=checkBox("조작하지 않을 때만 불투명도 낮춤",options.hideControl);
        input.addView(hide);
        int[] opacity={options.opacity};slider(input,"버튼 불투명도",options.opacity,40,100,5,n->opacity[0]=n);
        input.addView(text("전체 화면에서 손잡이를 끌어 옮길 수 있습니다. 도구 배치는 더보기에서 바꿉니다.",13,MUTED));
        link.addView(text("연결 자동화",16,ACCENT));
        CheckBox quick=checkBox("케이블 연결 시 마지막 설정으로 바로 시작",options.quick);
        CheckBox reconnect=checkBox("연결이 끊기면 같은 갤럭시에 다시 연결",options.reconnect);
        link.addView(quick);link.addView(reconnect);
        link.addView(text("인증과 화면 표시가 끝난 기기에만 적용합니다. 자동 재연결은 최대 3회 시도합니다.",13,MUTED));
        CheckBox background=checkBox("다른 앱을 열어도 USB 연결 유지",options.background);
        link.addView(background);
        link.addView(text("알림을 표시하고, 백그라운드에서 영상 표시와 클립보드 동기화는 멈춥니다.",13,MUTED));
        CheckBox clipboard=checkBox("앞에 열려 있을 때 텍스트 양방향 동기화",options.clipSync);
        link.addView(clipboard);
        link.addView(text("복사한 텍스트가 상대 기기의 클립보드를 덮어씁니다. 태블릿의 민감 표시 항목은 제외됩니다. 폰의 비밀번호·인증번호는 구별할 수 없습니다.",13,MUTED));
        if(!sessionDisplayed)link.addView(text("저장된 설정은 시작 화면의 연결 안내에서 백업하고 복원할 수 있습니다.",13,MUTED));
        View view=tabs(new String[]{"영상","입력","연결"},new View[]{video,input,link},0,i->{});
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("고급 설정").setView(view)
                .setNegativeButton("취소",null).setPositiveButton("적용",(d,w)->{
                    boolean ask=background.isChecked()&&!options.background;
                    options.hevc=hevc.isChecked();options.floor=limits[floor.getSelectedItemPosition()];
                    options.lowLatency=low.isChecked();options.audio=audio.isChecked();options.hid=hid.isChecked();
                    options.resize=resize.isChecked();options.stats=stats.isChecked();options.adaptive=adaptive.isChecked();
                    options.quick=quick.isChecked();options.reconnect=reconnect.isChecked();
                    if(!options.quick){quickStart.cancel();main.removeCallbacks(startAttached);}
                    if(!options.reconnect&&retry.waiting()){retry.cancel();main.removeCallbacks(tryReconnect);}
                    options.autoMeasure=measure.isChecked();options.background=background.isChecked();
                    options.clipSync=clipboard.isChecked();options.controller=controller.isChecked();
                    options.autoProfile=auto.isChecked();options.hideControl=hide.isChecked();options.opacity=opacity[0];
                    if(ask&&Build.VERSION.SDK_INT>=33&&checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                            !=android.content.pm.PackageManager.PERMISSION_GRANTED)
                        requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},73);
                    if(sessionDisplayed){
                        if(!options.autoMeasure)measureAt=0;
                        retry.displayed(profileKey,options.reconnect);pendingConfig.controller=options.controller;
                        controllers.enable(options.controller&&!session.hidFailed());
                        updateBackground();sync.pause();watchClipboard();revealControl();reconcileGame();
                        updateToolbarLabels();refreshStats();
                    }
                    updateAdvanced();saveChoices();
                }).create();
        showPanel(dialog);sizePanel(dialog,570,656);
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
        if(mapping!=null)mapping.display(gameProfile(),viewport(),sessionDisplayed&&options.game&&options.showMap&&bindKey==0,editing);
    }
    private void setEditing(boolean edit){
        if(edit&&(gameProfile().mapping.isEmpty()&&!gameProfile().stick&&!gameProfile().look)){
            toast("먼저 게임 매핑에서 키나 조이스틱을 추가하세요");return;
        }
        releaseInputs();bindKey=0;editing=edit;
        doneEditing.setVisibility(edit?View.VISIBLE:View.GONE);setTools(!edit);
        if(edit){if(editSnapshot==null)editSnapshot=new GameSnapshot();toast("키를 끌어 이동하세요. 뒤로 가면 변경을 취소합니다");hud.setVisibility(View.GONE);graph.setVisibility(View.GONE);}
        else{rememberChanges();texture.requestFocus();refreshStats();}
        updateMap();
    }
    private void discardEdit(){
        if(editSnapshot!=null){editSnapshot.restore();editSnapshot=null;}
        setEditing(false);toast("위치 변경을 취소했습니다");
    }
    private void toggleOverlay(){
        options.showMap=!options.showMap;saveChoices();updateMap();updateToolbarLabels();
        toast(options.showMap?"게임 키 표시 켜짐":"게임 키 표시 꺼짐");
    }
    private void reconcileGame(){
        if(!sessionDisplayed)return;
        boolean active=gameMode.reconcile(options.games,options.autoProfile,options.game);
        if(active!=options.game){releaseInputs();options.game=active;connectedStatus();}
        foregroundApp="";updateMap();
    }
    private void followApp(String name){
        if(!sessionDisplayed||!resumed||editing||dialogOpen||picker||bindKey!=0||!options.autoProfile||name.equals(foregroundApp))return;
        foregroundApp=name;
        boolean matched=options.games.linked(name)>=0;
        if(!matched&&!gameMode.automatic())return;
        releaseInputs();
        options.game=gameMode.follow(options.games,name,options.autoProfile,options.game);
        saveChoices();connectedStatus();updateMap();
        if(matched)toast("게임 프로필 · "+options.games.name());
    }
    private void launch(String name){
        if(!sessionDisplayed||!StreamOptions.packageName(name))return;
        send(ScrcpyWire.startApp(name));
        main.post(()->{if(sessionDisplayed)followApp(name);});
    }
    private final Map<String,AppCatalog.App> dockApps=new LinkedHashMap<>();
    private String appLabel(String id){
        AppCatalog.App app=dockApps.get(id);
        return app==null?id:app.label;
    }
    private void appIcon(TextView view,AppCatalog.App app){
        if(app==null||app.icon==null){icon(view,"apps",ACCENT,26);return;}
        android.graphics.drawable.BitmapDrawable drawable=new android.graphics.drawable.BitmapDrawable(getResources(),app.icon);
        drawable.setBounds(0,0,dp(34),dp(34));view.setCompoundDrawablePadding(dp(12));
        view.setCompoundDrawablesRelative(drawable,null,null,null);
    }
    private void loadApps(AlertDialog dialog,boolean refresh,Runnable ready){
        DexSession owner=session;
        owner.applications(refresh,apps->ui(()->{
            if(owner!=session||!sessionDisplayed)return;
            dockApps.clear();for(AppCatalog.App app:apps)dockApps.put(app.id,app);
            if(dialog.isShowing())ready.run();
        }));
    }
    private void appDock(){
        if(!sessionDisplayed)return;
        LinearLayout card=column();card.setPadding(dp(16),dp(6),dp(16),dp(12));
        ScrollView scroll=new ScrollView(this);scroll.addView(card);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("갤럭시 앱 독").setView(scroll)
                .setNeutralButton("목록 새로고침",null).setNegativeButton("닫기",null).create();
        Button all=button("앱 이름으로 검색하고 실행",()->{dialog.dismiss();chooseApp(0);});
        icon(all,"apps",ACCENT,20);card.addView(all);
        card.addView(text("즐겨찾기",15,ACCENT));
        LinearLayout favorites=column();card.addView(favorites);
        card.addView(button("즐겨찾기 추가",()->{dialog.dismiss();chooseApp(2);}));
        TextView startup=text("",15,ACCENT);card.addView(startup);
        card.addView(button("연결할 때 실행할 앱 선택",()->{dialog.dismiss();chooseApp(1);}));
        if(!options.startup.isEmpty())card.addView(button("자동 실행 해제",()->{
            options.startup="";saveChoices();dialog.dismiss();appDock();
        }));
        Runnable update=()->{
            startup.setText("연결할 때 실행  ·  "+(options.startup.isEmpty()?"없음":appLabel(options.startup)));
            favorites.removeAllViews();
            if(options.favorites.isEmpty())favorites.addView(text("앱을 추가하면 여기에서 바로 실행할 수 있습니다.",14,MUTED));
            for(String name:options.favorites){
                LinearLayout row=new LinearLayout(this);row.setPadding(0,dp(3),0,dp(3));favorites.addView(row);
                Button launch=button(appLabel(name),()->{dialog.dismiss();launch(name);});
                appIcon(launch,dockApps.get(name));launch.setGravity(Gravity.CENTER_VERTICAL|Gravity.START);
                launch.setTooltipText(name);row.addView(launch,new LinearLayout.LayoutParams(0,-2,1));
                Button remove=button("제거",()->{options.favorites.remove(name);saveChoices();dialog.dismiss();appDock();});
                paint(remove,PANEL,MUTED,0);row.addView(remove);
            }
        };
        update.run();showPanel(dialog);sizePanel(dialog,520,0);
        if(!options.startup.isEmpty()||!options.favorites.isEmpty())loadApps(dialog,false,update);
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v->{
            v.setEnabled(false);loadApps(dialog,true,()->{v.setEnabled(true);update.run();toast("앱 목록 "+dockApps.size()+"개");});
        });
    }
    private void chooseApp(int action){
        if(!sessionDisplayed)return;
        String[] titles={"앱 실행","연결 시 자동 실행","즐겨찾기 추가","게임 프로필에 앱 연결"};
        LinearLayout card=column();card.setPadding(dp(16),dp(6),dp(16),dp(4));
        EditText search=new EditText(this);search.setHint("앱 이름 또는 패키지명");search.setSingleLine(true);card.addView(search);
        TextView hint=text("갤럭시에서 앱 이름과 아이콘을 읽는 중…",13,MUTED);card.addView(hint);
        ListView list=new ListView(this);list.setDividerHeight(0);card.addView(list,new LinearLayout.LayoutParams(-1,0,1));
        List<AppCatalog.App> matches=new ArrayList<>();
        BaseAdapter adapter=new BaseAdapter(){
            @Override public int getCount(){return matches.size();}
            @Override public AppCatalog.App getItem(int i){return matches.get(i);}
            @Override public long getItemId(int i){return i;}
            @Override public View getView(int index,View previous,ViewGroup parent){
                AppCatalog.App app=matches.get(index);
                TextView item=previous instanceof TextView?(TextView)previous:text("",16,INK);
                item.setGravity(Gravity.CENTER_VERTICAL);item.setPadding(dp(8),dp(10),dp(5),dp(10));item.setMinHeight(dp(56));
                android.text.SpannableStringBuilder label=new android.text.SpannableStringBuilder(app.label);
                if(!app.label.equals(app.id)){
                    int start=label.length();label.append("\n").append(app.id);
                    label.setSpan(new android.text.style.RelativeSizeSpan(.77f),start,label.length(),0);
                    label.setSpan(new android.text.style.ForegroundColorSpan(MUTED),start,label.length(),0);
                }
                item.setText(label);appIcon(item,app);return item;
            }
        };
        list.setAdapter(adapter);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(titles[action]).setView(card)
                .setPositiveButton("패키지 직접 사용",null).setNegativeButton("닫기",null).create();
        Runnable filter=()->{
            String term=search.getText().toString().trim().toLowerCase(Locale.ROOT);
            matches.clear();
            for(AppCatalog.App app:dockApps.values())if(app.matches(term))matches.add(app);
            adapter.notifyDataSetChanged();
            hint.setText(dockApps.isEmpty()?"앱 목록을 읽을 수 없습니다. 패키지명을 직접 입력할 수 있습니다.":"검색 결과 "+matches.size()+"개");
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
                if(action==3){GameSnapshot before=new GameSnapshot();options.games.link(id);reconcileGame();if(before.changed())undoSnapshot=before;}
                saveChoices();dialog.dismiss();
                if(action==0)launch(id);else if(action==3)gameSettings();else appDock();
            }catch(IllegalArgumentException e){toast(e.getMessage());}
        };
        list.setOnItemClickListener((p,v,i,l)->accept.accept(matches.get(i).id));
        showPanel(dialog);
        sizePanel(dialog,560,570);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->accept.accept(search.getText().toString().trim()));
        loadApps(dialog,false,filter);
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
        fullScreen=enabled;updateToolbarLabels();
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
        releaseInputs();bindKey=0;gameMode.manual();options.game=!options.game;saveChoices();connectedStatus();updateMap();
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
    private LinearLayout column(){
        LinearLayout c=new LinearLayout(this);c.setOrientation(LinearLayout.VERTICAL);return c;
    }
    private View tabs(String[] labels,View[] contents,int selected,java.util.function.IntConsumer onTab){
        LinearLayout frame=column(),buttons=new LinearLayout(this);
        buttons.setPadding(dp(4),dp(4),dp(4),dp(4));buttons.setBackground(round(BG,14));
        Button[] choices=new Button[labels.length];
        ScrollView scroller=new ScrollView(this);LinearLayout pages=column();
        for(View content:contents){pages.addView(content);content.setVisibility(View.GONE);}
        scroller.addView(pages);
        java.util.function.IntConsumer select=n->{
            for(int i=0;i<choices.length;i++){
                choices[i].setSelected(i==n);
                choices[i].setTextColor(i==n?BG:INK);
                choices[i].setBackground(round(i==n?ACCENT:Color.TRANSPARENT,11));
                contents[i].setVisibility(i==n?View.VISIBLE:View.GONE);
            }
            scroller.scrollTo(0,0);onTab.accept(n);
        };
        for(int i=0;i<labels.length;i++){
            int idx=i;choices[i]=button(labels[i],()->select.accept(idx));
            choices[i].setTextSize(14);choices[i].setPadding(dp(2),dp(4),dp(2),dp(4));
            choices[i].setMinWidth(0);choices[i].setMinimumWidth(0);
            buttons.addView(choices[i],new LinearLayout.LayoutParams(0,-2,1));
        }
        frame.setPadding(dp(16),dp(6),dp(16),0);frame.addView(buttons);
        frame.addView(scroller,new LinearLayout.LayoutParams(-1,0,1));
        select.accept(selected);return frame;
    }
    private void sizePanel(AlertDialog d,int width,int height){
        Window w=d.getWindow();if(w==null)return;
        w.setBackgroundDrawable(round(PANEL,20));
        int maxW=root.getWidth()>0?root.getWidth():getResources().getDisplayMetrics().widthPixels;
        int maxH=root.getHeight()>0?root.getHeight():getResources().getDisplayMetrics().heightPixels;
        w.setLayout(Math.min(dp(width),maxW-dp(24)),WindowManager.LayoutParams.WRAP_CONTENT);
        if(height>0){
            View custom=w.findViewById(android.R.id.custom);
            if(custom!=null){
                ViewGroup.LayoutParams p=custom.getLayoutParams();
                p.height=Math.max(dp(140),Math.min(dp(height-120),Math.round(maxH*.88f)-dp(115)));
                custom.setLayoutParams(p);
            }
        }
    }
    private void profileDialog(int operation){
        EditText name=new EditText(this);name.setSingleLine(true);name.setHint("게임 이름");
        if(operation==2)name.setHint("복제할 프로필의 새 이름");
        if(operation==1){name.setText(options.games.name());name.selectAll();}
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(new String[]{"게임 프로필 추가","이름 변경","프로필 복제"}[operation])
                .setView(name).setPositiveButton("저장",null).setNegativeButton("취소",null).create();
        subDialog=dialog;dialog.setOnDismissListener(d->{if(subDialog==dialog)subDialog=null;});
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            try{
                if(operation==0)options.games.create(name.getText().toString());
                else if(operation==2)options.games.duplicate(name.getText().toString());
                else options.games.rename(name.getText().toString());
                dialog.dismiss();reconcileGame();reopenGameSettings();
            }catch(IllegalArgumentException e){name.setError(e.getMessage());}
        });
    }
    private void reopenGameSettings(){
        if(activeDialog!=null){activeDialog.setOnDismissListener(null);activeDialog.dismiss();activeDialog=null;}
        openGameSettings();
    }
    private int gamePage;
    private GameSnapshot editSnapshot,undoSnapshot;
    private final class GameSnapshot {
        final String games=options.games.encode();
        final boolean game=options.game,showMap=options.showMap;
        final String previousOwner=gameMode.owner();
        void restore(){
            releaseInputs();bindKey=0;
            options.games.restore(games);options.games.aspect(remoteWidth,remoteHeight);
            options.game=game;options.showMap=showMap;gameMode.restore(previousOwner);
            options.shortcuts.protectLegacy(options.games.mappedKeys());
            reconcileGame();saveChoices();updateMap();connectedStatus();
        }
        boolean changed(){return game!=options.game||showMap!=options.showMap||!games.equals(options.games.encode());}
    }
    private void gameSettings(){
        editSnapshot=new GameSnapshot();gamePage=0;openGameSettings();
    }
    private void rememberChanges(){
        if(editSnapshot!=null&&editSnapshot.changed())undoSnapshot=editSnapshot;
        editSnapshot=null;
        saveChoices();
    }
    private void openGameSettings(){
        if(session==null||!session.isReady())return;
        releaseInputs();bindKey=0;dialogOpen=true;
        GameProfiles.Profile p=gameProfile();
        LinearLayout card=column(),keys=column(),mousePage=column(),stickPage=column();
        CheckBox game=checkBox("게임 매핑 사용 · "+shortcut(Hotkeys.GAME),options.game);card.addView(game);
        game.setOnCheckedChangeListener((v,on)->{gameMode.manual();options.game=on;updateMap();});
        card.addView(text("이 갤럭시의 게임 프로필",14,ACCENT));
        Spinner profile=spinner(options.games.names());profile.setSelection(options.games.index());card.addView(profile);
        profile.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            public void onItemSelected(AdapterView<?> parent,View item,int index,long id){
                if(p!=gameProfile()||!profile.isAttachedToWindow()||index==options.games.index())return;
                options.games.select(index);reconcileGame();reopenGameSettings();
            }
            public void onNothingSelected(AdapterView<?> parent){}
        });
        LinearLayout actions=new LinearLayout(this);card.addView(actions);
        actions.addView(button("추가",()->profileDialog(0)),new LinearLayout.LayoutParams(0,-2,1));
        actions.addView(button("이름 변경",()->profileDialog(1)),new LinearLayout.LayoutParams(0,-2,1));
        actions.addView(button("복제",()->profileDialog(2)),new LinearLayout.LayoutParams(0,-2,1));
        Button remove=button("삭제",()->{
            subDialog=new AlertDialog.Builder(this).setMessage("‘"+options.games.name()+"’ 프로필과 키 지정을 삭제할까요?")
                .setNegativeButton("취소",null).setPositiveButton("삭제",(d,w)->{
                    options.games.deleteCurrent();reconcileGame();reopenGameSettings();
                }).show();
        });
        remove.setEnabled(options.games.names().length>1);actions.addView(remove,new LinearLayout.LayoutParams(0,-2,1));
        card.addView(button("앱 연결  ·  "+(p.app().isEmpty()?"없음":appLabel(p.app())),()->{activeDialog.dismiss();chooseApp(3);}));
        if(!p.app().isEmpty())card.addView(button("앱 연결 해제",()->{options.games.link("");reconcileGame();reopenGameSettings();}));
        LinearLayout files=new LinearLayout(this);card.addView(files);
        files.addView(button("프로필 내보내기",()->profileFile(true)),new LinearLayout.LayoutParams(0,-2,1));
        files.addView(button("가져오기",()->profileFile(false)),new LinearLayout.LayoutParams(0,-2,1));
        if(undoSnapshot!=null)card.addView(button("이전 변경 되돌리기",()->{
            GameSnapshot before=undoSnapshot;undoSnapshot=null;before.restore();editSnapshot=new GameSnapshot();reopenGameSettings();
        }));
        card.addView(text("복제한 프로필은 앱 연결 없이 저장됩니다. 키 위치와 감도는 그대로 복사됩니다.",13,MUTED));
        keys.addView(text("터치 위치와 키 · "+options.games.name(),15,ACCENT));
        keys.addView(button("게임 화면에서 키 위치 끌어 편집",()->{activeDialog.dismiss();setEditing(true);}));
        CheckBox overlay=checkBox("게임 화면에 키 표시",options.showMap);keys.addView(overlay);
        overlay.setOnCheckedChangeListener((v,on)->{options.showMap=on;updateMap();});
        CheckBox mouse=checkBox("왼쪽 클릭과 드래그를 터치로 전송",p.mouseTouch);mousePage.addView(mouse);
        mouse.setOnCheckedChangeListener((v,on)->p.mouseTouch=on);
        CheckBox stick=checkBox("WASD 가상 조이스틱",p.stick);stickPage.addView(stick);
        stick.setOnCheckedChangeListener((v,on)->{
            if(on&&!allowStick()){v.setChecked(false);return;}
            p.stick=on;if(on)game.setChecked(true);
        });
        stickPage.addView(button("이동 중심 지정  ·  "+percent(p.anchorX,p.anchorY),()->{
            if(allowStick())beginBinding(STICK_CENTER,"가상 조이스틱 중심");
        }));
        slider(stickPage,"조이스틱 반경",p.radius,2,30,1,n->p.radius=n);
        CheckBox look=checkBox("마우스 시점 · 잠금 "+shortcut(Hotkeys.LOOK)+" / 해제 "+shortcut(Hotkeys.UNLOCK),p.look);mousePage.addView(look);
        look.setOnCheckedChangeListener((v,on)->{p.look=on;if(on)game.setChecked(true);});
        mousePage.addView(button("시점 중심 지정  ·  "+percent(p.lookX,p.lookY),()->{
            beginBinding(LOOK_CENTER,"마우스 시점 중심");
        }));
        slider(mousePage,"가로 감도",p.sensitivity,10,400,5,n->p.sensitivity=n);
        slider(mousePage,"세로 감도",p.sensitivityY,10,400,5,n->p.sensitivityY=n);
        slider(mousePage,"마우스 가속",p.acceleration,0,100,5,n->p.acceleration=n);
        CheckBox x=checkBox("좌우 반전",p.invertX),y=checkBox("상하 반전",p.invertY);mousePage.addView(x);mousePage.addView(y);
        x.setOnCheckedChangeListener((v,on)->p.invertX=on);y.setOnCheckedChangeListener((v,on)->p.invertY=on);
        stickPage.addView(text("움직임을 제어할 게임 화면의 중심을 지정하세요. WASD 이동을 켜면 해당 키의 고정 터치보다 먼저 적용됩니다.",14,MUTED));
        Button capture=button("키 지정 시작",()->{});keys.addView(capture);
        final boolean[] listening={false};
        capture.setOnClickListener(v->{listening[0]=true;capture.setText("연결할 키를 누르세요 · Esc 취소");});
        LinearLayout mouseRow=new LinearLayout(this);keys.addView(mouseRow);
        for(int button:new int[]{1,2,4}){
            int code=BUTTON_CODE+button;
            mouseRow.addView(button(bindingName(code),()->beginBinding(code,bindingName(code))),new LinearLayout.LayoutParams(0,-2,1));
        }
        keys.addView(text("고정 위치를 지정하면 누르고 있는 동안 그 자리가 눌립니다. 같은 키를 지정하면 위치를 바꿀 수 있습니다.",14,MUTED));
        LinearLayout entries=new LinearLayout(this);entries.setOrientation(LinearLayout.VERTICAL);keys.addView(entries);
        for(Map.Entry<Integer,int[]> entry:p.mapping.entrySet()){
            int key=entry.getKey();int[] point=entry.getValue();
            Button row=button(bindingName(key)+"  ·  "+percent(point[0],point[1])+"  ·  삭제",()->{});
            row.setOnClickListener(v->{p.mapping.remove(key);entries.removeView(row);saveChoices();});
            entries.addView(row);
        }
        View panel=tabs(new String[]{"프로필","키 매핑","마우스","조이스틱"},new View[]{card,keys,mousePage,stickPage},
                gamePage,n->{gamePage=n;listening[0]=false;capture.setText("키 지정 시작");});
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("게임 조작  ·  "+options.games.name()).setView(panel)
                .setNegativeButton("변경 취소",(d,w)->{if(editSnapshot!=null){editSnapshot.restore();editSnapshot=null;}})
                .setPositiveButton("완료",null).create();
        activeDialog=dialog;
        dialog.setOnDismissListener(d->{
            if(activeDialog!=dialog)return;
            dialogOpen=false;activeDialog=null;
            if(bindKey==0&&!editing)rememberChanges();
            updateMap();texture.requestFocus();
            if(bindKey==0&&sessionDisplayed)connectedStatus();
        });
        dialog.setOnCancelListener(d->{if(sessionDisplayed&&editSnapshot!=null){editSnapshot.restore();editSnapshot=null;}});
        dialog.setOnKeyListener((d,key,event)->{
            if(!listening[0]||event.getAction()!=KeyEvent.ACTION_DOWN)return false;
            if(key==KeyEvent.KEYCODE_ESCAPE||key==KeyEvent.KEYCODE_BACK){
                listening[0]=false;capture.setText("키 지정 시작");return true;
            }
            if(options.shortcuts.resolve(key,0)>=0){toast("앱 단축키와 겹칩니다. 고급 설정의 입력 탭에서 변경하세요");return true;}
            if(p.stick&&GamePad.movementKey(key)){toast("WASD 고정 위치를 지정하려면 조이스틱을 먼저 꺼 주세요");return true;}
            if(key<=0||key==KeyEvent.KEYCODE_POWER||key==KeyEvent.KEYCODE_VOLUME_UP||key==KeyEvent.KEYCODE_VOLUME_DOWN
                    ||KeyEvent.isModifierKey(key)||event.getRepeatCount()>0)return true;
            beginBinding(key,bindingName(key));return true;
        });
        dialog.show();sizePanel(dialog,610,580);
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
    private boolean allowStick(){
        for(int key:new int[]{51,29,47,32})if(options.shortcuts.resolve(key,0)>=0){
            toast(bindingName(key)+" 키가 앱 단축키입니다. 단축키를 먼저 변경하세요");return false;
        }
        return true;
    }
    private void beginBinding(int code,String label){
        bindKey=code;
        if(activeDialog!=null)activeDialog.dismiss();
        status.setText(label+" · 게임 화면에서 위치를 누르세요");
        toast(label+" · 화면을 누르면 저장됩니다. 뒤로 가면 취소됩니다");
    }
    private void recordBinding(int[] point){
        int x=GameProfiles.unit(point[0],remoteWidth),y=GameProfiles.unit(point[1],remoteHeight);
        GameProfiles.Profile p=gameProfile();
        options.game=true;
        if(bindKey==STICK_CENTER){p.stick=true;p.anchorX=x;p.anchorY=y;}
        else if(bindKey==LOOK_CENTER){p.look=true;p.lookX=x;p.lookY=y;}
        else p.mapping.put(bindKey,new int[]{x,y});
        bindKey=0;rememberChanges();updateMap();status.setText("터치 위치 저장 완료 · "+percent(x,y));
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
        if(editing&&code==KeyEvent.KEYCODE_ESCAPE){if(event.getAction()==KeyEvent.ACTION_UP)discardEdit();return true;}
        if(canControl()&&event.getDeviceId()!=-1) {
            if(code==KeyEvent.KEYCODE_VOLUME_UP||code==KeyEvent.KEYCODE_VOLUME_DOWN||code==KeyEvent.KEYCODE_POWER) return super.dispatchKeyEvent(event);
            if(controllers.key(event))return true;
            if(event.getAction()==KeyEvent.ACTION_DOWN||event.getAction()==KeyEvent.ACTION_UP) {
                boolean down=event.getAction()==KeyEvent.ACTION_DOWN;
                if(bindKey!=0&&down&&(code==KeyEvent.KEYCODE_ESCAPE||code==KeyEvent.KEYCODE_BACK)){
                    bindKey=0;rememberChanges();updateMap();connectedStatus();toast("위치 지정 취소");return true;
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
    private void backupMenu(){
        if(busy||picker)return;
        showPanel(new AlertDialog.Builder(this).setTitle("전체 설정 백업 및 복원")
            .setMessage("현재 시작 설정과 폰별 영상·입력·연결 옵션, 도구 배치, 게임 프로필, 즐겨찾기를 파일로 저장합니다.\n\n"
                    +"USB 인증 키와 화면 복구 기록은 제외합니다. 백업은 암호화되지 않으며 앱 이름과 기기 식별용 해시가 들어 있습니다.")
            .setPositiveButton("백업 저장",(d,w)->backupPicker(true))
            .setNeutralButton("파일로 복원",(d,w)->backupPicker(false)).setNegativeButton("닫기",null).create());
    }
    private void backupPicker(boolean export){
        if(busy||picker)return;
        cancelReconnect();
        Intent intent=new Intent(export?Intent.ACTION_CREATE_DOCUMENT:Intent.ACTION_OPEN_DOCUMENT)
                .setType(export?"application/json":"*/*").addCategory(Intent.CATEGORY_OPENABLE);
        if(export)intent.putExtra(Intent.EXTRA_TITLE,"DeXTablet-settings.json");
        picker=true;
        try{startActivityForResult(intent,export?BACKUP:RESTORE);}
        catch(ActivityNotFoundException missing){picker=false;toast("파일 선택 앱이 없습니다");}
    }
    private void backupResult(Uri uri,boolean export){
        if(uri==null||!"content".equals(uri.getScheme())||busy)return;
        final org.json.JSONObject current;
        try{current=SettingsBackup.encode(options);}
        catch(org.json.JSONException e){toast("현재 설정을 읽을 수 없습니다");return;}
        AlertDialog wait=working(export?"설정 백업 중":"백업 확인 중");
        documents.execute(()->{
            try{
                if(export){
                    try(OutputStream out=getContentResolver().openOutputStream(uri,"wt")){
                        if(out==null)throw new IOException("파일을 만들 수 없습니다");
                        SettingsBackup.export(this,current,out);
                    }
                    ui(()->{wait.dismiss();toast("전체 설정을 저장했습니다");});return;
                }
                SettingsBackup data;
                try(InputStream in=getContentResolver().openInputStream(uri)){
                    if(in==null)throw new IOException("파일을 열 수 없습니다");
                    data=SettingsBackup.read(in);
                }
                String summary=data.preview(this);
                ui(()->{
                    wait.dismiss();
                    if(busy||picker)return;
                    showPanel(new AlertDialog.Builder(this).setTitle("전체 설정을 복원할까요?").setMessage(summary)
                            .setNegativeButton("취소",null).setPositiveButton("복원",(d,w)->restoreSettings(data)).create());
                });
            }catch(Exception problem){
                ui(()->{wait.dismiss();toast(export?"백업을 저장하지 못했습니다. 저장 위치와 공간을 확인하세요.":
                        "올바른 DeX Tablet 설정 백업을 선택하세요. 기존 설정은 유지됩니다.");});
            }
        });
    }
    private AlertDialog working(String title){
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(title).setView(new ProgressBar(this)).setCancelable(false).create();
        showPanel(dialog);return dialog;
    }
    private void restoreSettings(SettingsBackup data){
        if(busy||picker)return;
        cancelReconnect();AlertDialog wait=working("설정 복원 중");
        documents.execute(()->{
            try{
                data.restore(this);
                ui(()->{
                    wait.dismiss();acceptProfile(null);showChoices(data.current);scan();
                    toast("설정을 복원했습니다. 연결된 기기에는 해당 기기의 저장값이 우선합니다.");
                });
            }catch(Exception failure){ui(()->{wait.dismiss();toast("복원 실패 · "+failure.getMessage());});}
        });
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
                                releaseInputs();undoSnapshot=new GameSnapshot();games.aspect(remoteWidth,remoteHeight);options.games=games;
                                options.shortcuts.protectLegacy(games.mappedKeys());reconcileGame();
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
        transferButton.setText("전송 관리 · 폴더 검색 중");transferStatus("하위 폴더와 파일을 확인하고 있습니다");
        java.util.function.Consumer<String> finish=error->ui(()->{
            if(session!=owner||scanning!=scan)return;
            scanning=null;batchBusy=false;transferButton.setEnabled(true);transferButton.setVisibility(View.GONE);
            if(scan.cancelled()||error!=null||batch.items.isEmpty()){
                String result=scan.cancelled()?"폴더 검색 취소":"폴더를 열 수 없습니다 · "+error;
                finishFileDialog();status.setText(result);toast(result);return;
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
                        if(checked)selectedSizes.put(child,entry.size);else selectedSizes.remove(child);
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
        if(request==BACKUP||request==RESTORE){
            picker=false;dialogOpen=false;
            if(result==RESULT_OK&&data!=null)backupResult(data.getData(),request==BACKUP);
            return;
        }
        if(request<UPLOAD||request>GET_FOLDER)return;
        picker=false;dialogOpen=false;
        if(session!=null&&retainedTexture==null){session.setVideoVisible(true);if(sessionDisplayed)resetMeasurement();}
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
    private final Map<String,Long> selectedSizes=new HashMap<>();
    private AlertDialog fileDialog;
    private TextView fileDetails;
    private String transferMessage="";
    private void transferStatus(String message){
        transferMessage=message;status.setText(message);
        if(fileDialog!=null&&fileDialog.isShowing())fileDetails.setText(message);
        updateToolbarLabels();
    }
    private void fileManager(){
        if(session==null||!session.isReady()||!sessionDisplayed||picker)return;
        if(!batchBusy&&transfers!=null){pendingFiles();return;}
        AlertDialog.Builder builder=new AlertDialog.Builder(this).setTitle(batchBusy?"전송 관리":"파일 전송");
        if(batchBusy){
            LinearLayout content=column();content.setPadding(dp(20),dp(12),dp(20),dp(10));
            fileDetails=text(transferMessage,16,INK);content.addView(fileDetails);
            content.addView(text("닫아도 전송은 계속됩니다. 전송 속도와 남은 시간은 현재 파일을 기준으로 계산합니다.",14,MUTED));
            builder.setView(content).setNegativeButton("닫기",null)
                    .setPositiveButton(scanning!=null?"검색 중단":"전송 중단",(d,w)->confirmCancel());
        }else{
            builder.setItems(new String[]{"파일 보내기","폴더 보내기","파일 또는 폴더 받기"},(d,index)->{
                DexSession owner=session;
                main.post(()->{
                    if(owner!=session||!sessionDisplayed||batchBusy||transfers!=null)return;
                    if(index==0)pickUpload();
                    else if(index==1)pickFolder();
                    else{chosen.clear();selectedSizes.clear();browse("/sdcard/Download");}
                });
            }).setNegativeButton("닫기",null);
        }
        fileDialog=builder.create();showPanel(fileDialog);
        if(batchBusy)fileDialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(DANGER);
    }
    private void confirmCancel(){
        final TransferPlan job=scanning!=null?scanning:transfers==null?null:transfers.plan;
        if(!batchBusy||job==null||job.cancelled())return;
        boolean searching=job==scanning;
        showPanel(new AlertDialog.Builder(this).setTitle(searching?"폴더 검색을 취소할까요?":"전송을 취소할까요?")
                .setMessage(searching?"진행 중인 폴더 검색을 중단합니다.":"완료한 파일은 남겨 두고 미완료 파일만 나중에 다시 시도할 수 있습니다.")
                .setNegativeButton("계속 진행",null).setPositiveButton(searching?"검색 취소":"전송 취소",(d,w)->{
                    if(!batchBusy||session==null||job!=(scanning!=null?scanning:transfers==null?null:transfers.plan))return;
                    job.cancel();session.cancelTransfer();transferButton.setEnabled(false);
                    transferStatus(searching?"폴더 검색 취소 중":"파일 전송 취소 중");
                }).create());
    }
    private void finishFileDialog(){
        if(fileDialog!=null&&fileDialog.isShowing())fileDialog.dismiss();
        fileDialog=null;fileDetails=null;updateToolbarLabels();
    }
    private void pendingFiles(){
        if(transfers==null||transfers.owner!=session||batchBusy)return;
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
                    if(session!=failed.owner||transfers!=failed||!session.isReady()||batchBusy)return;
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
            transferButton.setText("전송 관리 · 전송 중");next();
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
                finishFileDialog();
                status.setText(message);toast(message);return;
            }
            String label=(folder==null?"파일 ":"폴더·파일 ")+plan.position()+" / "+plan.total();
            transferButton.setText("전송 관리 · "+label);transferStatus(label+" · 준비 중");
            final long expected=folder!=null?folder.items.get(position).size:request==UPLOAD?-1L:selectedSizes.getOrDefault(paths.get(position),-1L);
            documents.execute(()->{
                Uri created=request==DOWNLOAD?target:null;
                try{
                    if(!owner.isReady()||plan.cancelled())throw new IOException("전송 종료");
                    if(request==SEND_FOLDER){
                        FolderBatch.Item item=folder.items.get(position);
                        InputStream stream=item.directory?null:getContentResolver().openInputStream(item.uri);
                        if(!item.directory&&stream==null)throw new IOException("파일을 읽을 수 없습니다");
                        owner.uploadFolderItem(stream,folder,item,plan,progress(label,plan,expected),path->complete(path!=null,null));
                    }else if(request==UPLOAD){
                        Uri source=sources.get(position);
                        String name="file";long size=-1;
                        try(Cursor cursor=getContentResolver().query(source,null,null,null,null)){
                            if(cursor!=null&&cursor.moveToFirst()){
                                int n=cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME),s=cursor.getColumnIndex(OpenableColumns.SIZE);
                                if(n>=0&&!cursor.isNull(n))name=cursor.getString(n);
                                if(s>=0&&!cursor.isNull(s))size=cursor.getLong(s);
                            }
                        }catch(UnsupportedOperationException ignored){/* Optional file metadata. */}
                        names[position]=name;
                        InputStream input=getContentResolver().openInputStream(source);
                        if(input==null)throw new IOException("선택한 파일을 열 수 없습니다");
                        owner.transferUpload(input,name,plan,progress(label,plan,size),path->complete(path!=null,null));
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
                        owner.transferDownload(path,output,plan,progress(label,plan,expected),ok->complete(ok,file));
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
    private AdbSync.Progress progress(String label,TransferPlan plan,long size){
        TransferMeter meter=new TransferMeter(size,SystemClock.elapsedRealtime());
        return new AdbSync.Progress(){
            long last;
            public void bytes(long n){
                long now=SystemClock.elapsedRealtime();
                if(now-last<320&&n!=size)return;
                last=now;String details=meter.describe(n,now);
                ui(()->{
                    if(transfers==null||transfers.plan!=plan||plan.cancelled()||!batchBusy)return;
                    transferStatus(label+" · "+details);
                    transferButton.setText("전송 관리  ·  "+(size>0&&n<=size?(int)(100.0*n/size)+"%":label));
                });
            }
        };
    }
    private void exitDialog(){
        if(session==null)return;
        String warning=batchBusy||scanning!=null?"진행 중인 파일 작업이 중단됩니다. 전송이 끝나지 않은 파일은 다시 보내야 합니다.":
                transfers!=null?"아직 전송하지 못한 파일의 재시도 목록이 사라집니다.":"사용 중인 창이 닫히고 태블릿으로의 입력과 영상 전송이 중지됩니다.";
        showPanel(new AlertDialog.Builder(this).setTitle("DeX 연결을 종료할까요?").setMessage(warning)
                .setPositiveButton("연결 종료",(d,w)->stopManually()).setNegativeButton("계속 사용",null).create());
        activeDialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(DANGER);
    }
    @Override public void onBackPressed(){if(editing)discardEdit();else if(bindKey!=0){bindKey=0;rememberChanges();updateMap();connectedStatus();toast("위치 지정 취소");}else if(fullScreen)setFullScreen(false);else if(session!=null)exitDialog();else super.onBackPressed();}
    private void help(){new AlertDialog.Builder(this).setTitle("유선 연결 안내").setMessage(
            "1. 이 앱을 화면을 표시할 안드로이드 태블릿에 설치합니다. Android 9 이상, USB 호스트/OTG와 호환되는 영상 디코더가 필요합니다. 갤럭시에 앱을 설치할 필요는 없습니다.\n\n"
            +"2. DeX를 지원하는 갤럭시의 개발자 옵션에서 USB 디버깅을 켭니다. USB 데이터 케이블로 두 기기를 연결합니다. 태블릿 쪽 USB 환경설정에서 ‘이 기기’가 USB 제어 주체인지 확인합니다. 필요하면 태블릿 쪽 OTG 어댑터를 사용합니다.\n\n"
            +"3. 앱에서 갤럭시를 선택하고 시작합니다. 태블릿의 USB 접근과 갤럭시의 디버깅 연결을 각각 허용합니다.\n\n"
            +"4. 키보드 설정에서 갤럭시의 물리 키보드 언어를 한국어/영어로 설정합니다. 한/영 버튼, Shift+Space 또는 설정한 전환 키를 사용합니다. 물리 키보드 연결 실패를 감지하면 일반 키보드로 전환합니다.\n\n"
            +"5. 종료 버튼을 누른 뒤 케이블을 분리합니다. 기본 종료 메뉴는 Ctrl+Alt+Esc이며 고급 설정의 입력 탭에서 바꿀 수 있습니다.\n\n"
            +"태블릿에 연결한 USB 저장장치는 파일 선택기를 통해 이용합니다. USB 장치 자체의 공유, 마이크 입력, 웹캠, 랜카드 전달은 제공하지 않습니다.\n\n"
            +"실기기 검증 전 개발 빌드입니다. 잠금 화면·DRM 앱은 검은 화면이 나올 수 있습니다.\n\n"
            +"scrcpy 4.1 · Genymobile / Romain Vimont · Apache-2.0\nhttps://github.com/Genymobile/scrcpy").setPositiveButton("확인",null).show();}
    private void ui(Runnable runnable){main.post(()->{if(!isFinishing()&&!isDestroyed())runnable.run();});}
    private void toast(String message){Toast.makeText(this,message,Toast.LENGTH_LONG).show();}
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private TextView text(String value,int size,int color){TextView t=new TextView(this);t.setText(value);t.setTextSize(size);t.setTextColor(color);t.setPadding(0,dp(5),0,dp(5));return t;}
    private Button button(String value,Runnable action){Button b=new Button(this);ThemeKit.basic(b);b.setText(value);b.setOnClickListener(v->action.run());return b;}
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
        if(sessionDisplayed&&session!=null&&!picker&&measureAt==0&&measurement==null&&options.autoMeasure)resetMeasurement();
        if(sessionDisplayed&&options.background&&!keepAlive)updateBackground();
        if(!busy){main.removeCallbacks(tryReconnect);main.postDelayed(tryReconnect,500);
            main.removeCallbacks(startAttached);main.postDelayed(startAttached,500);}
        scheduleResize();
    }
    @Override protected void onPause(){resumed=false;measurement=null;measureAt=0;clipboardUntil=0;sync.pause();releaseInputs();super.onPause();}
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
