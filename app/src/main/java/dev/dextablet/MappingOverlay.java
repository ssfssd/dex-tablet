package dev.dextablet;

import android.content.Context;
import android.graphics.*;
import android.view.*;
import dev.dextablet.core.*;
import java.util.*;
import java.util.function.IntFunction;

/** Drawn in exactly the same viewport as the decoded frame. Hidden labels never intercept touches. */
final class MappingOverlay extends View {
    private static final int STICK=-1,LOOK=-2;
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final IntFunction<String> name;
    private final float dp;
    private GameProfiles.Profile profile;
    private Viewport fit;
    private int drag;
    private boolean editing;
    MappingOverlay(Context context,IntFunction<String> name){
        super(context);this.name=name;dp=getResources().getDisplayMetrics().density;
        setVisibility(GONE);
    }
    void display(GameProfiles.Profile p,Viewport view,boolean show,boolean edit){
        profile=p;fit=view;editing=edit;
        if(!edit)drag=0;
        setVisibility(show||edit?VISIBLE:GONE);
        setContentDescription(edit?"게임 키 위치 편집":"게임 키 위치 표시");
        invalidate();
    }
    private Map<Integer,int[]> points(){
        Map<Integer,int[]> all=new LinkedHashMap<>(profile.mapping);
        if(profile.stick)all.put(STICK,new int[]{profile.anchorX,profile.anchorY});
        if(profile.look)all.put(LOOK,new int[]{profile.lookX,profile.lookY});
        return all;
    }
    private float x(int[] p){return fit.left+fit.width*p[0]/10000f;}
    private float y(int[] p){return fit.top+fit.height*p[1]/10000f;}
    @Override protected void onDraw(Canvas c){
        if(fit==null||profile==null)return;
        paint.setTextAlign(Paint.Align.CENTER);
        for(Map.Entry<Integer,int[]> entry:points().entrySet()){
            int id=entry.getKey();float x=x(entry.getValue()),y=y(entry.getValue());
            String label=id==STICK?"WASD":id==LOOK?"시점":name.apply(id).replace("마우스 ","");
            paint.setTextSize(13*dp);float r=editing?23*dp:18*dp;
            float half=Math.max(r,paint.measureText(label)*.5f+7*dp);
            paint.setStyle(Paint.Style.FILL);paint.setColor(editing?0xe3182c42:0x9f101722);
            c.drawRoundRect(x-half,y-r,x+half,y+r,r,r,paint);
            paint.setColor(drag==id?0xffffbf70:0xff60e5ca);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(1.5f*dp);
            c.drawRoundRect(x-half,y-r,x+half,y+r,r,r,paint);
            if(id==STICK)c.drawCircle(x,y,Math.min(fit.width,fit.height)*profile.radius/100f,paint);
            paint.setStyle(Paint.Style.FILL);paint.setColor(Color.WHITE);c.drawText(label,x,y-(paint.ascent()+paint.descent())/2,paint);
        }
    }
    @Override public boolean onTouchEvent(MotionEvent event){
        if(!editing)return false;
        int action=event.getActionMasked();
        if(action==MotionEvent.ACTION_DOWN){
            drag=0;double nearest=42*dp;
            for(Map.Entry<Integer,int[]> entry:points().entrySet()){
                double d=Math.hypot(x(entry.getValue())-event.getX(),y(entry.getValue())-event.getY());
                if(d<nearest){nearest=d;drag=entry.getKey();}
            }
        }else if(drag!=0&&(action==MotionEvent.ACTION_MOVE||action==MotionEvent.ACTION_UP)){
            int[] pt=fit.map(event.getX(),event.getY(),true);
            if(pt!=null){
                int ux=GameProfiles.unit(pt[0],fit.remoteWidth),uy=GameProfiles.unit(pt[1],fit.remoteHeight);
                if(drag==STICK){profile.anchorX=ux;profile.anchorY=uy;}
                else if(drag==LOOK){profile.lookX=ux;profile.lookY=uy;}
                else profile.mapping.put(drag,new int[]{ux,uy});
            }
        }
        if(action==MotionEvent.ACTION_UP){drag=0;performClick();}
        if(action==MotionEvent.ACTION_CANCEL)drag=0;
        invalidate();return true;
    }
    @Override public boolean performClick(){super.performClick();return true;}
}
