package dev.dextablet.core;

/** An idle desktop has neither new frames nor unanswered control writes. */
public final class StreamHealth {
    public static final int NONE=0, REFRESH=1, PROBE=2, DISCONNECT=3;
    private long in=-1,out=-1,since=-1;
    private boolean probed,refreshed,link;
    public void reset(){in=out=since=-1;probed=refreshed=link=false;}
    public int inspect(long now,long received,long rendered,boolean unanswered,boolean readTrouble){
        boolean blocked=unanswered||readTrouble;
        boolean moving=in>=0&&received>in;
        boolean advanced=rendered!=out;
        in=received;out=rendered;
        if(link!=blocked||(!blocked&&advanced)){since=-1;refreshed=probed=false;}
        link=blocked;
        if(!blocked&&(!moving||advanced)&&since<0)return NONE;
        if(since<0)since=now;
        long age=now-since;
        if(!blocked&&!refreshed&&age>=3000){refreshed=true;return REFRESH;}
        if(!probed&&age>=(blocked?3000:7000)){probed=true;return PROBE;}
        if(age>=18000&&(blocked||moving))return DISCONNECT;
        return NONE;
    }
}
