package dev.dextablet.core;

import java.util.*;
import java.nio.ByteBuffer;
import java.io.ByteArrayOutputStream;

/** One consumer, ordered button edges and a replaceable tail of pointer samples. */
public final class ControlQueue {
    private static final int LIMIT=256;
    private static final class Event {
        final byte[] bytes;
        final long at;
        final Long motion;
        Event(byte[] bytes,long at) {
            this.bytes=bytes; this.at=at;
            motion=bytes.length==32&&bytes[0]==2&&(bytes[1]==2||bytes[1]==7)
                    ?ByteBuffer.wrap(bytes).getLong(2):null;
        }
    }
    private final LinkedList<Event> queue=new LinkedList<>();
    private final Map<Long,byte[]> heldTouches=new LinkedHashMap<>();
    private final Set<Integer> heldKeys=new HashSet<>();
    private final Map<Integer,Integer> hidSizes=new TreeMap<>();
    private boolean closed;
    private long merged;
    private volatile long lastWaitNanos;
    private long lastTake;
    public synchronized boolean offer(byte[] bytes) {
        if(closed)return false;
        Event e=new Event(bytes,System.nanoTime());
        if(e.motion!=null) {
            Iterator<Event> it=queue.descendingIterator();
            while(it.hasNext()) {
                Event old=it.next();
                if(old.motion==null)break;
                if(old.motion.equals(e.motion)){it.remove();merged++;break;}
            }
            if(queue.size()>=LIMIT-32){merged++;return true;}
        }
        if(queue.size()>=LIMIT) {
            // Never block Android's UI. Restore only inputs that actually left the queue.
            queue.clear();
            for(byte[] last:heldTouches.values()) {
                byte[] up=last.clone(); up[1]=1;
                Arrays.fill(up,22,32,(byte)0);
                queue.add(new Event(up,e.at));
            }
            for(int key:heldKeys)queue.add(new Event(ScrcpyWire.key(1,key,0,0),e.at));
            for(Map.Entry<Integer,Integer> device:hidSizes.entrySet())
                queue.add(new Event(ScrcpyWire.hidReport(device.getKey(),new byte[device.getValue()]),e.at));
            notifyAll();return false;
        }
        queue.add(e); notifyAll(); return true;
    }
    private void track(byte[] data) {
        if(data[0]==2&&data.length==32) {
            long id=ByteBuffer.wrap(data).getLong(2);
            if(data[1]==1)heldTouches.remove(id);
            else if(data[1]==0||data[1]==2)heldTouches.put(id,data);
        } else if(data[0]==0&&data.length==14) {
            int key=ByteBuffer.wrap(data).getInt(2);
            if(data[1]==0)heldKeys.add(key);else heldKeys.remove(key);
        } else if(data[0]==13&&data.length>=5)hidSizes.put(ByteBuffer.wrap(data).getShort(1)&65535,data.length-5);
        else if(data[0]==14&&data.length==3)hidSizes.remove(ByteBuffer.wrap(data).getShort(1)&65535);
    }
    public synchronized byte[] take() throws InterruptedException {
        while(queue.isEmpty()&&!closed)wait();
        if(closed)return null;
        Event e=queue.removeFirst();
        lastTake=System.nanoTime();lastWaitNanos=lastTake-e.at;
        track(e.bytes);
        if(queue.isEmpty())return e.bytes;
        ByteArrayOutputStream batch=new ByteArrayOutputStream();
        batch.write(e.bytes,0,e.bytes.length);
        while(!queue.isEmpty()&&batch.size()+queue.getFirst().bytes.length<=8192) {
            byte[] next=queue.removeFirst().bytes;track(next);batch.write(next,0,next.length);
        }
        return batch.toByteArray();
    }
    public synchronized int depth(){return queue.size();}
    public synchronized long merged(){return merged;}
    public long lastWaitNanos(){return lastWaitNanos;}
    public synchronized long recentWaitNanos(){
        long now=System.nanoTime();
        if(!queue.isEmpty())return now-queue.getFirst().at;
        return lastTake==0||now-lastTake>3000000000L?-1:lastWaitNanos;
    }
    public synchronized void close(){closed=true;queue.clear();notifyAll();}
}
