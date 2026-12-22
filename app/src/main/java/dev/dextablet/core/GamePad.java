package dev.dextablet.core;

/** One continuous thumbstick gesture plus an independent relative mouse swipe. */
public final class GamePad {
    private static final long STICK=65,LOOK=66;
    private final TouchState touches;
    private int keys;
    private double x,y;
    public GamePad(TouchState touches){this.touches=touches;}
    private static int bit(int key){
        switch(key){case 51:return 1;case 29:return 2;case 47:return 4;case 32:return 8;default:return 0;}
    }
    public static boolean movementKey(int code){return bit(code)!=0;}
    private int held(int mask){return (keys&mask)==0?0:1;}
    public boolean key(int code,boolean down,GameProfiles.Profile profile,int w,int h){
        int flag=bit(code);
        if(flag==0||!profile.stick)return false;
        int next=down?keys|flag:keys&~flag;
        if(next==keys)return true;
        keys=next;
        if(keys==0){touches.up(STICK);return true;}
        int cx=GameProfiles.pixel(profile.anchorX,w),cy=GameProfiles.pixel(profile.anchorY,h);
        if(!touches.held(STICK))touches.down(STICK,cx,cy,w,h);
        int dx=held(8)-held(2),dy=held(4)-held(1);
        double reach=profile.radius*Math.min(w,h)/100d/Math.max(1,Math.hypot(dx,dy));
        touches.move(STICK,bound(cx+dx*reach,w),bound(cy+dy*reach,h));
        return true;
    }
    private static int bound(double value,int size){return (int)Math.round(Math.max(0,Math.min(size-1,value)));}
    public void look(float dx,float dy,GameProfiles.Profile profile,int w,int h){
        if(!profile.look||(dx==0&&dy==0)||!Float.isFinite(dx)||!Float.isFinite(dy))return;
        if(!touches.held(LOOK)){
            x=GameProfiles.pixel(profile.lookX,w);y=GameProfiles.pixel(profile.lookY,h);
            touches.down(LOOK,(int)x,(int)y,w,h);
        }
        double scale=profile.sensitivity/100d*Math.min(w,h)/1080d;
        x+=dx*scale;y+=dy*scale;
        touches.move(LOOK,bound(x,w),bound(y,h));
        if(x<=0||x>=w-1||y<=0||y>=h-1)stopLook();
    }
    public void stopLook(){touches.up(LOOK);}
    public void release(){keys=0;touches.up(STICK);stopLook();}
}
