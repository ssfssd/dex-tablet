package dev.dextablet.core;

import java.util.*;
import java.util.function.Consumer;

/** Android pointer ids, game keys and the mapped mouse live in disjoint ranges. */
public final class TouchState {
    public static final long MOUSE=64, KEY_BASE=1000;
    private final Map<Long,int[]> active=new LinkedHashMap<>();
    private final Consumer<byte[]> output;
    public TouchState(Consumer<byte[]> output){this.output=output;}
    public boolean held(long id){return active.containsKey(id);}
    public int count(){return active.size();}
    public void down(long id,int x,int y,int w,int h) {
        if(active.size()>=10||held(id))return;
        active.put(id,new int[]{x,y,w,h});
        output.accept(ScrcpyWire.touch(0,id,x,y,w,h,1,0,0));
    }
    public void move(long id,int x,int y) {
        int[] p=active.get(id);
        if(p==null||(p[0]==x&&p[1]==y))return;
        p[0]=x;p[1]=y;
        output.accept(ScrcpyWire.touch(2,id,x,y,p[2],p[3],1,0,0));
    }
    public void up(long id) {
        int[] p=active.remove(id);
        if(p!=null)output.accept(ScrcpyWire.touch(1,id,p[0],p[1],p[2],p[3],0,0,0));
    }
    public void cancelFingers(){
        for(long id:new ArrayList<>(active.keySet()))if(id<MOUSE)up(id);
    }
    public void release(){for(long id:new ArrayList<>(active.keySet()))up(id);}
    public void clear(){active.clear();}
    public static int pixel(int percent,int size){
        return (int)Math.round((size-1)*Math.max(0,Math.min(100,percent))/100d);
    }
}
