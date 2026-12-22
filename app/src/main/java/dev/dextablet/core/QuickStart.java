package dev.dextablet.core;

/** An attach event can start only the corresponding authorized device, once. */
public final class QuickStart {
    private String pending;
    public void attached(String path){pending=path;}
    public void cancel(){pending=null;}
    public boolean matches(String path){return pending!=null&&pending.equals(path);}
    public boolean consume(String path,String profileKey,boolean optedIn){
        if(!matches(path))return false;
        cancel();
        return profileKey!=null&&optedIn;
    }
}
