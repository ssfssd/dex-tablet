package dev.dextablet.core;

public final class StreamOptions {
    private StreamOptions(){}
    public static boolean codecConstrained(boolean hevc,boolean mirror,int expectedW,int expectedH,int w,int h,int floor){
        int requested=Math.max(expectedW,expectedH),actual=Math.max(w,h);
        return hevc&&!mirror&&actual<Math.min(floor,requested)&&actual*4<requested*3;
    }
    public static String screen(int mode,int id,int width,int height,int dpi,boolean fit){
        if(mode==2)return " display_id=0 max_size="+Math.max(width,height);
        if(mode==1){
            if(id<=0)throw new IllegalArgumentException("보조화면 ID가 없습니다");
            return " display_id="+id;
        }
        return " new_display="+width+"x"+height+"/"+dpi+(fit?" flex_display=true":"");
    }
    public static boolean packageName(String name){
        return name!=null&&name.length()<=255&&name.matches("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+");
    }
}
