package dev.dextablet.core;

import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

public final class SessionStats {
    public final AtomicLong rendered=new AtomicLong(), skipped=new AtomicLong(), received=new AtomicLong();
    private long previousRender,previousReceive,previousTime=System.nanoTime();
    private double displayedFps,receivedFps;
    public synchronized String snapshot(ControlQueue controls) {
        long now=System.nanoTime(),elapsed=now-previousTime;
        if(elapsed>=500000000L) {
            long r=rendered.get(),v=received.get();
            displayedFps=(r-previousRender)*1e9/elapsed;
            receivedFps=(v-previousReceive)*1e9/elapsed;
            previousRender=r;previousReceive=v;previousTime=now;
        }
        return String.format(Locale.ROOT,"수신 %.0f · 표시 %.0f FPS · 생략 %d\n입력 대기 %.1f ms · 대기열 %d · 이동 병합 %d",
                receivedFps,displayedFps,skipped.get(),controls.lastWaitNanos()/1e6,controls.depth(),controls.merged());
    }
}
