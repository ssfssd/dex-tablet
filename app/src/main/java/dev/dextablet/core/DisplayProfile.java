package dev.dextablet.core;

/** Select a tablet-sized desktop without depending on a particular brand or aspect ratio. */
public final class DisplayProfile {
    public interface DecoderSupport { String decoder(int width,int height,int fps); }
    public static DecoderSupport prefer(DecoderSupport selected,DecoderSupport fallback){
        return (w,h,f)->{
            String decoder=selected.decoder(w,h,f);
            return decoder!=null?decoder:fallback.decoder(w,h,f);
        };
    }
    public final int width,height,dpi,fps,bitRate;
    public final String decoder;
    private DisplayProfile(int width,int height,int fps,String decoder) {
        this.width=width;this.height=height;this.fps=fps;this.decoder=decoder;
        dpi=Math.max(120,Math.min(320,(Math.min(width,height)*160/720+7)/8*8));
        bitRate=(int)Math.max(2000000,Math.min(12000000,(long)width*height*fps/16));
    }
    private DisplayProfile(int w,int h,int density,int rate,int mbps,String name) {
        width=w; height=h; dpi=density; fps=rate; bitRate=mbps*1000000; decoder=name;
    }
    // The phone determines aspect and orientation. This probe only selects a likely decoder.
    public static DisplayProfile mirror(int edge,int fps,int mbps,DecoderSupport support){
        if(edge<240||edge>4096||(edge&1)!=0)
            throw new IllegalArgumentException("긴 변은 240~4096 사이의 짝수로 입력하세요");
        int shortEdge=Math.max(240,(edge*9/16)&~1);
        return custom(edge,shortEdge,150,fps,mbps,prefer(support,(w,h,f)->support.decoder(h,w,f)));
    }
    public static DisplayProfile custom(int width,int height,int dpi,int fps,int mbps,DecoderSupport support) {
        if(width<240||height<240||width>4096||height>4096||(width|height)%2!=0)
            throw new IllegalArgumentException("가로·세로는 240~4096 사이의 짝수로 입력하세요");
        if(dpi<100||dpi>640)throw new IllegalArgumentException("DPI는 100~640 사이로 입력하세요");
        if(fps!=30&&fps!=60&&fps!=90&&fps!=120)throw new IllegalArgumentException("최대 FPS는 30, 60, 90, 120 중 선택하세요");
        if(mbps<1||mbps>100)throw new IllegalArgumentException("비트레이트는 1~100 Mbps 사이로 입력하세요");
        String decoder=support.decoder(width,height,fps);
        if(decoder==null)throw new IllegalArgumentException("지원하지 않는 해상도와 FPS 조합입니다. FPS 또는 해상도를 낮춰 보세요");
        return new DisplayProfile(width,height,dpi,fps,mbps,decoder);
    }
    // Preserve persisted values 0..3 from 0.5.0.
    public static final int AUTO=0, SHARP=1, LIGHT=2, CUSTOM=3, SMOOTH=4, OFFICE=5, GAME=6;
    public static DisplayProfile choose(int viewWidth,int viewHeight,int quality,DecoderSupport support) {
        return choose(viewWidth,viewHeight,quality,support,1280,120);
    }
    public static DisplayProfile choose(int viewWidth,int viewHeight,int quality,DecoderSupport support,int floor,int refresh) {
        int requested=quality==SHARP?2560:quality==LIGHT?1280:1920;
        int[] rates=quality==LIGHT?new int[]{30}:quality==GAME?new int[]{120,90,60,30}
                :quality==SMOOTH?new int[]{90,60,30}:new int[]{60,30};
        boolean fluid=quality==AUTO||quality==SMOOTH||quality==GAME;
        int minimum=Math.min(floor,Math.min(requested,Math.max(viewWidth,viewHeight))/16*16);
        DecoderSupport capped=(w,h,f)->f<=Math.max(30,refresh)?support.decoder(w,h,f):null;
        DisplayProfile p;
        try{
            p=best(viewWidth,viewHeight,requested,rates,fluid,
                    (w,h,f)->Math.max(w,h)<minimum?null:capped.decoder(w,h,f));
        }catch(IllegalArgumentException unavailable){
            p=best(viewWidth,viewHeight,requested,rates,false,capped);
        }
        if(quality==OFFICE||quality==GAME){
            int mbps=quality==OFFICE?8:p.fps>60?16:10;
            return new DisplayProfile(p.width,p.height,p.dpi,p.fps,mbps,p.decoder);
        }
        return p;
    }
    /** Reuse the session's selected decoder. A resize cannot change codec or rate. */
    public static int[] fit(int width,int height,int edge,int fps,String decoder,DecoderSupport support){
        if(width<240||height<240||edge<240||decoder==null)return null;
        try{
            DisplayProfile p=best(width,height,edge,new int[]{fps},false,
                (w,h,f)->decoder.equals(support.decoder(w,h,f))?decoder:null);
            return new int[]{p.width,p.height};
        }catch(IllegalArgumentException unsupported){return null;}
    }
    private static DisplayProfile best(int vw,int vh,int limit,int[] rates,boolean fluid,DecoderSupport support){
        if(vw<=0||vh<=0)throw new IllegalArgumentException("태블릿 화면 크기를 아직 확인하지 못했습니다");
        int max=Math.max(vw,vh),start=Math.min(limit,max)/16*16;
        int[] edges={start,3200,2560,2240,1920,1600,1280,960,640};
        DisplayProfile best=null;
        int previous=Integer.MAX_VALUE;
        for(int edge:edges){
            if(edge>start||edge>=previous)continue;
            previous=edge;
            int w=(int)((long)vw*edge/max)/16*16,h=(int)((long)vh*edge/max)/16*16;
            if(Math.min(w,h)<240)continue;
            for(int fps:rates){
                if(best!=null&&fps<=best.fps)break;
                String decoder=support.decoder(w,h,fps);
                if(decoder==null)continue;
                best=new DisplayProfile(w,h,fps,decoder);
                if(!fluid||fps==rates[0])return best;
                break;
            }
        }
        if(best!=null)return best;
        throw new IllegalArgumentException("사용 가능한 H.264 디코더/화면 구성을 찾지 못했습니다. 다른 태블릿이 필요할 수 있습니다");
    }
}
