package dev.dextablet.core;

/** One sample per second. Low source FPS alone is normal on a static desktop. */
public final class AdaptiveQuality {
    private long time=-1,received,rendered,skipped;
    private int strain;
    public void reset(){time=-1;strain=0;}
    public boolean sample(long now,long in,long out,long dropped,long decodeNanos,long usbNanos){
        long elapsed=now-time,frames=in-received,shown=out-rendered,missed=dropped-skipped;
        boolean active=time>=0&&elapsed>=700&&elapsed<=1800&&frames>0&&
                (frames*1000>=12*elapsed||missed>0||shown*4<frames*3);
        time=now;received=in;rendered=out;skipped=dropped;
        boolean slow=active&&(missed*5>=frames||shown*4<frames*3||decodeNanos>=70000000||usbNanos>=90000000);
        strain=slow?strain+1:0;
        if(strain<5)return false;
        strain=0;return true;
    }
    public static int nextEdge(int current){
        for(int limit:new int[]{3200,2560,2240,1920,1600,1280,960,640})if(limit<current)return limit;
        return current;
    }
    public static int nextFps(int current){
        return current>90?90:current>60?60:30;
    }
    public static int supportedFps(int current,int width,int height,DisplayProfile.DecoderSupport support){
        for(int rate:new int[]{90,60,30})if(rate<current&&support.decoder(width,height,rate)!=null)return rate;
        return current;
    }
    public static int lowerRate(int current){
        return Math.min(current,Math.max(2000000,current*7/10));
    }
}
