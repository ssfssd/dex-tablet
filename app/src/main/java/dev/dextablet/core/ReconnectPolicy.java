package dev.dextablet.core;

/** Scope retries to the last successfully displayed phone in this foreground session. */
public final class ReconnectPolicy {
    private String expected;
    private int attempts;
    public void displayed(String key,boolean enabled){
        if(!enabled||key==null){cancel();return;}
        if(!key.equals(expected))attempts=0;
        expected=key;
    }
    /** Called only by the still-active session after 30 s of uninterrupted use. */
    public void stable(String key){if(matches(key))attempts=0;}
    public boolean waiting(){return expected!=null;}
    public boolean matches(String key){return expected!=null&&expected.equals(key);}
    public boolean beginAttempt(){
        if(!waiting()||attempts>=3){cancel();return false;}
        attempts++;return true;
    }
    public int delayMs(){return (attempts+1)*1000;}
    public void cancel(){expected=null;attempts=0;}
}
