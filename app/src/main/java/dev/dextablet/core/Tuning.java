package dev.dextablet.core;

import java.util.Locale;

/** Compare motion samples; never classify a static desktop as a slow display. */
public final class Tuning {
    private Tuning(){}
    public static final class Result {
        public final String message;
        public final int fps,edge;
        public final boolean compatibility;
        private final boolean change;
        private Result(String message,int fps,int edge,boolean compatibility,boolean change){
            this.message=message;this.fps=fps;this.edge=edge;this.compatibility=compatibility;this.change=change;
        }
        public boolean actionable(){return change;}
    }
    public static String assess(float[][] history,int cap,int edge,int floor){
        return measure(history,cap,edge,floor).message;
    }
    public static Result measure(float[][] history,int cap,int edge,int floor){
        int nextFps=cap,nextEdge=edge;
        boolean compatibility=false;
        int n=0,strained=0,link=0;
        double shown=0,received=0;
        for(int i=Math.max(0,history.length-15);i<history.length;i++){
            float[] p=history[i];
            if(p[0]<5)continue;
            n++;received+=p[0];shown+=p[1];
            if(p[1]<p[0]*.8||p[4]>Math.max(35,2500/cap))strained++;
            if(p[5]>90)link++;
        }
        if(n<5)return new Result("활동 표본 부족 · 창을 움직이거나 영상을 재생한 뒤 다시 측정하세요.",cap,edge,false,false);
        String action;
        if(link*2>=n)action="USB 응답 지연 · 허브와 케이블을 확인하고 파일 전송을 잠시 멈춰 보세요.";
        else if(strained*3>=n){
            int lower=Math.max(floor,AdaptiveQuality.nextEdge(edge));
            if(lower<edge){nextEdge=lower;action="긴 변 "+lower+" px로 낮추기를 권장합니다.";}
            else if(cap>30){nextFps=AdaptiveQuality.nextFps(cap);action="다음 연결에서 최대 "+nextFps+" FPS를 권장합니다.";}
            else{compatibility=true;action="저지연 모드와 H.264를 권장합니다.";}
        }else if(cap>=90&&received/n<cap*.65){nextFps=60;action="수신 속도를 고려해 최대 60 FPS를 권장합니다.";}
        else action="현재 설정 유지를 권장합니다.";
        String message=String.format(Locale.KOREA,"활동 표본 %d개 · 평균 수신 %.0f / 표시 %.0f FPS\n%s",n,received/n,shown/n,action);
        return new Result(message,nextFps,nextEdge,compatibility,compatibility||nextEdge!=edge||nextFps!=cap);
    }
}
