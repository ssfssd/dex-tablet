package dev.dextablet.core;

import java.util.*;

/** UI-thread batch state. Indexes always refer to the original, immutable picker result. */
public final class TransferPlan {
    public static final class Selection {
        private final LinkedHashSet<String> selected=new LinkedHashSet<>();
        public void choose(String path,boolean checked){if(checked)selected.add(path);else selected.remove(path);}
        public boolean contains(String path){return selected.contains(path);}
        public int count(){return selected.size();}
        public ArrayList<String> paths(){return new ArrayList<>(selected);}
        public void clear(){selected.clear();}
    }
    private final List<Integer> pending;
    private final List<Integer> failed=new ArrayList<>();
    private int cursor,done;
    private boolean inFlight;
    private volatile boolean cancelled;
    public TransferPlan(int count){
        pending=new ArrayList<>(count);
        for(int i=0;i<count;i++)pending.add(i);
    }
    private TransferPlan(List<Integer> indices){pending=indices;}
    public int take(){
        if(inFlight)throw new IllegalStateException("전송 중");
        if(cancelled||cursor>=total())return -1;
        inFlight=true;return pending.get(cursor);
    }
    public void finish(boolean ok){
        if(!inFlight)throw new IllegalStateException("진행 중인 파일 없음");
        if(ok)done++;else failed.add(pending.get(cursor));
        inFlight=false;cursor++;
    }
    public void cancel(){cancelled=true;}
    public boolean cancelled(){return cancelled;}
    public int total(){return pending.size();}
    public int success(){return done;}
    public int position(){return cursor+1;}
    public List<Integer> retryIndices(){
        List<Integer> result=new ArrayList<>(failed);
        result.addAll(pending.subList(cursor,total()));return result;
    }
    public TransferPlan retry(){return new TransferPlan(retryIndices());}
}
