package dev.dextablet;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.view.*;
import android.widget.*;

/** Shared visual language for connection, tools and settings. */
final class ThemeKit {
    static final int BG=0xff0c131e, PANEL=0xff152232, SUB=0xff203146, EDGE=0xff30445b,
            INK=0xfff1f6fc, MUTED=0xffadc0d4, ACCENT=0xff64e5ca, DANGER=0xffffaaa2, DIM=0xff8297ad;
    private ThemeKit(){}
    static int dp(Context c,int n){return Math.round(c.getResources().getDisplayMetrics().density*n);}
    static GradientDrawable shape(Context c,int color,int radius,int stroke){
        GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(c,radius));
        if(stroke!=0)d.setStroke(Math.max(1,dp(c,1)),stroke);
        return d;
    }
    static void paint(Button b,int fill,int text,int stroke){
        Context c=b.getContext();StateListDrawable states=new StateListDrawable();
        states.addState(new int[]{-android.R.attr.state_enabled},shape(c,0xff233243,12,0));
        states.addState(new int[]{android.R.attr.state_focused},shape(c,fill,12,0xff9fc5ff));
        states.addState(new int[]{},shape(c,fill,12,stroke));
        b.setBackgroundTintList(null);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x32ffffff),states,null));
        b.setTextColor(new ColorStateList(new int[][]{{-android.R.attr.state_enabled},{}},new int[]{0xff98aabb,text}));
    }
    static void basic(Button b){
        Context c=b.getContext();
        b.setAllCaps(false);b.setMinWidth(0);b.setMinimumWidth(0);b.setMinHeight(dp(c,48));b.setMinimumHeight(dp(c,48));
        b.setStateListAnimator(null);b.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        b.setTextSize(14);b.setPadding(dp(c,9),dp(c,8),dp(c,9),dp(c,8));
        b.setCompoundDrawablePadding(dp(c,7));b.setGravity(Gravity.CENTER);
        paint(b,SUB,INK,0);
    }
    static void icon(TextView v,String name,int color,int size){
        v.setCompoundDrawablesRelativeWithIntrinsicBounds(new Glyph(v.getContext(),name,color,size),null,null,null);
        v.setCompoundDrawablePadding(dp(v.getContext(),8));
    }
    static final class Glyph extends Drawable {
        private final String name;private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int size;
        Glyph(Context c,String name,int color,int size){
            this.name=name;this.size=dp(c,size);p.setColor(color);p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);p.setStrokeJoin(Paint.Join.ROUND);p.setStrokeWidth(1.85f);
        }
        @Override public int getIntrinsicWidth(){return size;}
        @Override public int getIntrinsicHeight(){return size;}
        @Override public void setAlpha(int alpha){p.setAlpha(alpha);}
        @Override public void setColorFilter(ColorFilter filter){p.setColorFilter(filter);}
        @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
        private void box(Canvas c,float l,float t,float r,float b,float radius){c.drawRoundRect(l,t,r,b,radius,radius,p);}
        private void line(Canvas c,float... xy){
            for(int i=2;i<xy.length;i+=2)c.drawLine(xy[i-2],xy[i-1],xy[i],xy[i+1],p);
        }
        @Override public void draw(Canvas c){
            Rect b=getBounds();c.save();c.translate(b.left,b.top);c.scale(b.width()/24f,b.height()/24f);
            switch(name){
                case "brand":box(c,1.5f,3,22,17,3);c.drawRect(13,10,24,19,solid(BG));box(c,14,10,22,22,2);line(c,17,19.5f,19,19.5f);line(c,7,20,11,20);break;
                case "display":box(c,2,3,22,17,2);line(c,12,17,12,21);line(c,7,21,17,21);break;
                case "phone":box(c,6,2,18,22,3);line(c,10,19,14,19);break;
                case "settings":for(int y:new int[]{6,12,18}){int x=y==12?15:9;line(c,3,y,x-2,y);line(c,x+2,y,21,y);c.drawCircle(x,y,2,p);}break;
                case "help":c.drawCircle(12,12,9.5f,p);c.drawArc(9,6,15,12,190,230,false,p);line(c,13.5f,11.6f,12,13,12,14);c.drawPoint(12,17,p);break;
                case "play":line(c,7,4,20,12,7,20,7,4);break;
                case "full":line(c,9,4,4,4,4,9);line(c,15,4,20,4,20,9);line(c,4,15,4,20,9,20);line(c,20,15,20,20,15,20);break;
                case "apps":for(int x:new int[]{3,14})for(int y:new int[]{3,14})box(c,x,y,x+7,y+7,2);break;
                case "performance":line(c,3,20,3,5);line(c,3,20,21,20);line(c,6,15,10,10,14,13,21,5);break;
                case "refresh":c.drawArc(4,4,20,20,-35,290,false,p);line(c,16,8,21,8,21,3);break;
                case "game":{Path path=new Path();path.moveTo(8,6);path.lineTo(16,6);path.cubicTo(21,6,24,19,20,19);
                    path.lineTo(15,15);path.lineTo(9,15);path.lineTo(4,19);path.cubicTo(0,19,3,6,8,6);c.drawPath(path,p);
                    line(c,6,11,10,11);line(c,8,9,8,13);c.drawPoint(15.5f,12,p);c.drawPoint(18,10,p);break;}
                case "files":line(c,2,19,2,5,9,5,12,8,22,8,22,19,2,19);line(c,3,11,21,11);break;
                case "more":for(int x:new int[]{5,12,19})c.drawCircle(x,12,1.7f,solid(p.getColor()));break;
                case "back":line(c,19,12,4,12);line(c,11,5,4,12,11,19);break;
                case "home":line(c,2,11,12,3,22,11);line(c,5,9,5,21,10,21,10,15,14,15,14,21,19,21,19,9);break;
                case "keyboard":box(c,1,5,23,19,3);for(int y:new int[]{9,12})for(int x=5;x<=19;x+=3)c.drawPoint(x,y,p);line(c,8,15.5f,16,15.5f);break;
                case "sound":line(c,3,9,7,9,12,5,12,19,7,15,3,15,3,9);c.drawArc(8,7,18,17,-45,90,false,p);c.drawArc(5,3,23,21,-45,90,false,p);break;
                case "end":box(c,5,5,19,19,3);break;
                case "check":line(c,4,12,10,18,20,6);break;
                case "clock":c.drawCircle(12,12,9,p);line(c,12,6,12,12,16,14);break;
                case "clip":box(c,5,4,19,22,2);box(c,9,2,15,6,1);line(c,9,11,15,11);line(c,9,15,13,15);break;
                case "mouse":box(c,5,2,19,22,7);line(c,12,6,12,9);break;
                case "attach":line(c,8,2,8,7);line(c,16,2,16,7);line(c,5,7,19,7,19,12,15,16,9,16,5,12,5,7);line(c,12,16,12,22);break;
                default:box(c,4,4,20,20,4);line(c,8,12,16,12);line(c,12,8,12,16);
            }
            c.restore();
        }
    }
    private static Paint solid(int color){Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);p.setColor(color);return p;}
    static final class LinkArt extends View {
        private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dots=solid(0xff294058),ring=solid(PANEL);
        private final LinearGradient wallpaper=new LinearGradient(133,20,277,113,0xff204771,0xff236967,Shader.TileMode.CLAMP);
        private static final float[] GRAPH={214,85,226,72,226,72,237,78,237,78,247,65,247,65,259,69};
        private static final float[] CHECK={99,67,102,70,102,70,107,64};
        private boolean ready;
        LinkArt(Context c){super(c);setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);}
        void ready(boolean value){if(ready!=value){ready=value;invalidate();}}
        private void panel(Canvas c,float l,float t,float r,float b,float a,int color){
            p.setStyle(Paint.Style.FILL);p.setColor(color);c.drawRoundRect(l,t,r,b,a,a,p);
        }
        @Override protected void onDraw(Canvas c){
            float scale=Math.min(getWidth()/320f,getHeight()/136f);
            c.save();c.translate((getWidth()-320*scale)/2,(getHeight()-136*scale)/2);c.scale(scale,scale);
            int accent=ready?ACCENT:0xff8bafde;
            for(int y=12;y<=124;y+=14)for(int x=12;x<=308;x+=14)c.drawCircle(x,y,1,dots);
            panel(c,127,13,294,121,11,0xff5d7894);panel(c,129,15,292,119,9,0xff0c1724);
            p.setShader(wallpaper);
            panel(c,134,20,287,114,5,0xffeeeeee);p.setShader(null);
            panel(c,146,33,228,91,4,0xff20394f);panel(c,146,33,228,43,4,0xff47617c);
            panel(c,153,50,181,83,2,0xff3b5975);panel(c,187,50,216,53,1,0xff86a0be);
            panel(c,187,58,210,61,1,0xff67809a);panel(c,203,54,270,98,6,0xffa0dace);
            panel(c,208,59,265,93,3,0xff204050);p.setColor(ACCENT);p.setStrokeWidth(2);
            c.drawLines(GRAPH,p);
            panel(c,189,104,233,109,2,0xff82b4b9);
            panel(c,30,23,79,111,9,0xff7793ae);panel(c,32,25,77,109,7,0xff0c1724);
            panel(c,36,30,73,104,4,0xff234c61);panel(c,40,39,69,59,3,0xff499094);
            for(int i=0;i<3;i++)for(int j=0;j<2;j++)panel(c,40+i*10,65+j*11,48+i*10,73+j*11,2,j==0?0xff648aaa:0xff5faeab);
            panel(c,47,97,62,99,1,0xff92bdbb);
            panel(c,79,66,127,69,1,accent);panel(c,79,63,85,72,2,accent);panel(c,121,63,127,72,2,accent);
            c.drawCircle(103,67.5f,11,ring);c.drawCircle(103,67.5f,8,p);p.setStrokeWidth(2);p.setColor(BG);
            if(ready)c.drawLines(CHECK,p);
            else for(int x=100;x<=106;x+=3)c.drawCircle(x,67.5f,.85f,p);
            c.restore();
        }
    }
}
