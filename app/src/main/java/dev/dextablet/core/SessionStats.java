package dev.dextablet.core;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/** All durations use a local monotonic clock. Never subtract a phone timestamp from tablet time. */
public final class SessionStats {
    public interface Writer { void write(byte[] batch) throws IOException; }
    public final AtomicLong rendered=new AtomicLong(), skipped=new AtomicLong(), received=new AtomicLong();
    private static final long WINDOW=3000000000L;
    private final LongSupplier clock;
    private final Samples usb=new Samples(), ack=new Samples(), decode=new Samples();
    private final LinkedHashMap<Long,Long> pending=new LinkedHashMap<>();
    private long previousRender,previousReceive,previousTime,writingSince;
    private boolean writing,waitingAck;
    private long packetStart;
    private double displayedFps,receivedFps;
    private long videoBytes,lastFrame;
    private final Samples intervals=new Samples();
    private final ArrayDeque<float[]> history=new ArrayDeque<>();
    public synchronized void frame(int bytes){videoBytes+=bytes;received.incrementAndGet();}
    public synchronized void presented(long nanoTime){
        if(lastFrame!=0&&nanoTime>lastFrame&&nanoTime-lastFrame<500000000L)
            intervals.add(clock.getAsLong(),nanoTime-lastFrame);
        lastFrame=nanoTime;rendered.incrementAndGet();
    }
    public synchronized boolean stuck(){
        long now=clock.getAsLong();
        return (waitingAck&&now-packetStart>=3000000000L)||(writing&&now-writingSince>=3000000000L);
    }
    public synchronized float[][] series(){return history.toArray(new float[0][]);}
    private static final class Samples {
        final long[] timestamp=new long[384],duration=new long[384];
        int count,next;
        void add(long now,long nanos){
            timestamp[next]=now;duration[next]=Math.max(0,nanos);
            next=(next+1)%duration.length;count=Math.min(count+1,duration.length);
        }
        long percentile(long now){
            long[] values=new long[count];int n=0;
            for(int i=0;i<count;i++)if(now-timestamp[i]<=WINDOW)values[n++]=duration[i];
            if(n==0)return -1;
            Arrays.sort(values,0,n);
            return values[(n*95-1)/100];
        }
    }
    public SessionStats(){this(System::nanoTime);}
    public SessionStats(LongSupplier clock){this.clock=clock;previousTime=clock.getAsLong();}
    public void write(byte[] batch,Writer writer)throws IOException{
        synchronized(this){writingSince=clock.getAsLong();writing=true;}
        try{writer.write(batch);}
        finally{
            synchronized(this){
                long now=clock.getAsLong();usb.add(now,now-writingSince);writing=false;
            }
        }
    }
    public synchronized void submitted(long pts){
        if(pending.size()>=128)pending.remove(pending.keySet().iterator().next());
        pending.put(pts,clock.getAsLong());
    }
    public synchronized void decoded(long pts){
        Long start=pending.remove(pts);
        if(start!=null){long now=clock.getAsLong();decode.add(now,now-start);}
    }
    public synchronized void resetDecoder(){
        pending.clear();decode.count=decode.next=0;intervals.count=intervals.next=0;lastFrame=0;
    }
    private long usbDelay(long now){
        long delay=usb.percentile(now);
        return writing?Math.max(delay,now-writingSince):delay;
    }
    public synchronized long decodeDelayNanos(){return decode.percentile(clock.getAsLong());}
    public synchronized long usbDelayNanos(){return usbDelay(clock.getAsLong());}
    synchronized void sentPacket(){packetStart=clock.getAsLong();waitingAck=true;}
    synchronized void acknowledged(){
        if(!waitingAck)return;
        long now=clock.getAsLong();ack.add(now,now-packetStart);waitingAck=false;
    }
    public synchronized long ackDelayNanos(){
        long now=clock.getAsLong(),value=ack.percentile(now);
        return waitingAck?Math.max(value,now-packetStart):value;
    }
    private static String ms(long nanos){return nanos<0?"—":String.format(Locale.ROOT,"%.1f",nanos/1e6);}
    private boolean visible=true;
    public synchronized void visible(boolean show){
        if(show==visible)return;
        visible=show;restartSampling();
    }
    public synchronized void restartSampling(){
        previousTime=clock.getAsLong();previousReceive=received.get();previousRender=rendered.get();
        receivedFps=displayedFps=0;videoBytes=0;history.clear();
        usb.count=usb.next=ack.count=ack.next=0;
        resetDecoder();
    }
    public synchronized void tick(){
        if(!visible)return;
        long now=clock.getAsLong(),elapsed=now-previousTime;
        if(elapsed>=500000000L) {
            long r=rendered.get(),v=received.get();
            displayedFps=(r-previousRender)*1e9/elapsed;
            receivedFps=(v-previousReceive)*1e9/elapsed;
            previousRender=r;previousReceive=v;previousTime=now;
            if(history.size()==60)history.removeFirst();
            history.addLast(new float[]{(float)receivedFps,(float)displayedFps,(float)(videoBytes*8000d/elapsed),
                    Math.max(0,intervals.percentile(now))/1e6f,Math.max(0,decode.percentile(now))/1e6f,
                    Math.max(0,Math.max(usbDelay(now),ackDelayNanos()))/1e6f});
            videoBytes=0;
        }
    }
    public synchronized String snapshot(ControlQueue controls) {
        tick();long now=clock.getAsLong();
        return String.format(Locale.ROOT,"수신 %.0f · 표시 %.0f FPS · 생략 %d\n입력 대기 %s ms · 대기열 %d · 병합 %d\nUSB %s · 응답 %s · 디코딩 %s ms (P95)",
                receivedFps,displayedFps,skipped.get(),ms(controls.recentWaitNanos()),controls.depth(),controls.merged(),
                ms(usbDelay(now)),ms(ackDelayNanos()),ms(decode.percentile(now)));
    }
}
