package dev.dextablet;

import android.content.Context;
import android.graphics.Typeface;
import android.view.*;
import android.widget.*;
import dev.dextablet.core.DisplayProfile;
import static dev.dextablet.ThemeKit.*;

/** Responsive landing view. All quality selections keep the chosen phone screen. */
final class SetupPanel extends ScrollView {
    interface Actions {
        void mode(int index);
        void quality(int index);
        void scan();
        void connect(boolean previous);
        void settings();
        void help();
    }
    final Spinner devices;
    final Button connect,scan,last;
    private final LinearLayout columns,left,right;
    private final TextView caption,tip,preview,modeHint,deviceLabel,state;
    private final TextView[] stages=new TextView[4];
    private final Button[] modes=new Button[3],qualities=new Button[7];
    private final ThemeKit.LinkArt art;
    private final String[] modeNames={"가상화면","미러링","보조화면"};
    private final int[] modeId={0,2,1};
    private final String[] descriptions={"독립된 작업 공간에서 여러 창을 엽니다.","폰 화면을 그대로 표시합니다. 모바일 게임에 적합합니다.","호환 모드입니다. 갤럭시에도 작은 보조화면이 표시됩니다."};
    private boolean wide;
    private int px(int v){return dp(getContext(),v);}
    SetupPanel(Context c,Actions action){
        super(c);setBackgroundColor(BG);setFillViewport(true);setOverScrollMode(OVER_SCROLL_IF_CONTENT_SCROLLS);
        LinearLayout outer=column();outer.setGravity(Gravity.CENTER);
        addView(outer,new ScrollView.LayoutParams(-1,-2));
        columns=new LinearLayout(c);outer.addView(columns,new LinearLayout.LayoutParams(-1,-2));
        left=panel();right=panel();columns.addView(left);columns.addView(right);
        state=label("USB 연결 대기",15,MUTED,true);icon(state,"attach",ACCENT,20);
        left.addView(state);art=new ThemeKit.LinkArt(c);left.addView(art,new LinearLayout.LayoutParams(-1,px(124)));
        deviceLabel=label("갤럭시를 연결하세요",21,INK,true);left.addView(deviceLabel);
        caption=label("",14,MUTED,false);left.addView(caption);
        devices=new Spinner(c);devices.setBackgroundColor(SUB);devices.setContentDescription("연결할 갤럭시");
        devices.setMinimumHeight(px(48));left.addView(devices);
        LinearLayout steps=new LinearLayout(c);steps.setPadding(0,px(10),0,px(6));left.addView(steps);
        String[] names={"USB 감지","접근 허용","폰 인증","화면 준비"};
        for(int i=0;i<4;i++){
            stages[i]=label(names[i],12,MUTED,true);
            stages[i].setGravity(Gravity.CENTER);stages[i].setPadding(0,px(8),0,px(8));
            equal(steps,stages[i],i);
        }
        tip=label("",13,MUTED,false);tip.setMinLines(2);left.addView(tip);
        LinearLayout links=new LinearLayout(c);left.addView(links);
        scan=make("다시 찾기",action::scan);icon(scan,"refresh",ACCENT,17);equal(links,scan,0);
        Button guide=make("연결 안내",action::help);icon(guide,"help",MUTED,17);equal(links,guide,1);
        right.addView(label("실행 방식",17,INK,true));
        LinearLayout modeRow=new LinearLayout(c);right.addView(modeRow);
        for(int i=0;i<modes.length;i++){
            int id=modeId[i];Button b=make(modeNames[i],()->action.mode(id));modes[id]=b;equal(modeRow,b,i);
        }
        modeHint=label("",13,MUTED,false);right.addView(modeHint);
        right.addView(label("화면 품질",17,INK,true));
        String[] labels={"자동","고화질","가볍게","직접 설정","부드럽게","사무용","게임용"};
        int[] order={0,5,6,1,4,2};
        for(int row=0;row<2;row++){
            LinearLayout line=new LinearLayout(c);right.addView(line);
            for(int col=0;col<3;col++){
                int id=order[row*3+col];
                Button b=make(labels[id],()->action.quality(id));
                qualities[id]=b;equal(line,b,col);
            }
        }
        LinearLayout custom=new LinearLayout(c);right.addView(custom);
        Button detail=make("직접 설정",()->action.quality(DisplayProfile.CUSTOM));qualities[DisplayProfile.CUSTOM]=detail;
        equal(custom,detail,0);
        Button more=make("고급 설정",action::settings);icon(more,"settings",MUTED,18);equal(custom,more,1);
        preview=label("",14,ACCENT,true);preview.setGravity(Gravity.CENTER);preview.setMinLines(2);
        preview.setPadding(px(5),px(11),px(5),px(11));right.addView(preview);
        connect=make("유선 DeX 시작",()->action.connect(false));connect.setTextSize(17);
        connect.setMinHeight(px(54));paint(connect,ACCENT,BG,0);right.addView(connect);
        last=make("마지막 설정으로 바로 시작",()->action.connect(true));last.setVisibility(GONE);
        paint(last,PANEL,ACCENT,0);right.addView(last);
        arrange(0);
    }
    private LinearLayout column(){LinearLayout v=new LinearLayout(getContext());v.setOrientation(LinearLayout.VERTICAL);return v;}
    private LinearLayout panel(){
        LinearLayout v=column();v.setGravity(Gravity.CENTER_VERTICAL);
        v.setBackground(shape(getContext(),PANEL,22,EDGE));v.setPadding(px(20),px(14),px(20),px(18));return v;
    }
    private void equal(LinearLayout row,View v,int index){
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,-2,1);
        p.setMargins(index==0?0:px(6),px(3),0,px(3));row.addView(v,p);
    }
    private Button make(String label,Runnable run){
        Button b=new Button(getContext());basic(b);b.setText(label);b.setOnClickListener(v->run.run());return b;
    }
    private TextView label(String s,int sp,int color,boolean bold){
        TextView v=new TextView(getContext());v.setText(s);v.setTextSize(sp);v.setTextColor(color);
        if(bold)v.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        v.setPadding(0,px(6),0,px(6));return v;
    }
    private void arrange(int w){
        wide=w>=px(790);
        int pad=Math.max(0,(w-px(wide?1100:560))/2);
        columns.setPadding(pad,px(5),pad,px(5));
        columns.setOrientation(wide?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
        left.setLayoutParams(wide?new LinearLayout.LayoutParams(0,-1,.94f):new LinearLayout.LayoutParams(-1,-2));
        LinearLayout.LayoutParams p=wide?new LinearLayout.LayoutParams(0,-1,1.06f):new LinearLayout.LayoutParams(-1,-2);
        p.setMargins(wide?px(16):0,wide?0:px(12),0,0);right.setLayoutParams(p);
        art.setVisibility(wide?VISIBLE:GONE);
    }
    private int arrangedWidth=-1;
    @Override protected void onMeasure(int width,int height){
        int w=MeasureSpec.getSize(width);
        if(arrangedWidth!=w){arrangedWidth=w;arrange(w);}
        super.onMeasure(width,height);
    }
    private void select(Button[] buttons,int choice){
        for(int i=0;i<buttons.length;i++){
            boolean on=i==choice;Button b=buttons[i];b.setSelected(on);
            paint(b,on?0xff173f42:SUB,on?ACCENT:INK,on?ACCENT:0);
        }
    }
    void display(DeviceProfile p,String estimate,boolean valid){
        select(modes,p.mode);select(qualities,p.quality);
        modeHint.setText(descriptions[p.mode]);preview.setText(estimate);preview.setTextColor(valid?ACCENT:DANGER);
    }
    void step(int step){
        art.ready(step>0);
        for(int i=0;i<4;i++){
            boolean done=i<step;
            stages[i].setTextColor(done?ACCENT:i==step?INK:DIM);
            stages[i].setBackground(shape(getContext(),done?0xff173f42:BG,8,i==step?EDGE:0));
        }
    }
    void detected(String name,boolean permission,boolean saved,String reason,String advice,boolean valid){
        boolean found=name!=null;
        devices.setVisibility(devices.getCount()>1?VISIBLE:GONE);
        deviceLabel.setText(found?name:reason==null?"갤럭시를 연결하세요":"연결을 확인하세요");
        state.setText(found?"갤럭시 감지됨":reason==null?"USB 연결 대기":"USB 연결 확인");
        state.setTextColor(found?ACCENT:MUTED);
        caption.setText(reason!=null?reason:found?permission?"태블릿에서 USB 접근을 허용했습니다.":"시작하면 USB 접근 권한을 요청합니다.":"데이터 전송이 가능한 USB 케이블을 사용하세요.");
        tip.setText(advice);step(found?permission?2:1:0);
        connect.setEnabled(found&&valid);connect.setText(!found?(reason!=null?"연결 상태 확인":"연결 대기 중"):!valid?"화면 설정 확인":"유선 DeX 시작");
        last.setVisibility(found&&(saved||!permission)?VISIBLE:GONE);
        last.setEnabled(found);scan.setEnabled(true);
    }
}
