package dev.dextablet.core;

/** Only turn off mapping that was enabled by this app association. Manual choices win. */
public final class GameMode {
    private String owner;
    public boolean automatic(){return owner!=null;}
    public void manual(){owner=null;}
    public String owner(){return owner;}
    public void restore(String app){owner=app;}
    public boolean follow(GameProfiles games,String name,boolean enabled,boolean playing){
        if(enabled&&games.activate(name)){
            if(!playing||automatic())owner=name;
            return true;
        }
        if(!automatic())return playing;
        owner=null;return false;
    }
    public boolean reconcile(GameProfiles games,boolean enabled,boolean playing){
        if(automatic()&&(!enabled||!owner.equals(games.current().app()))){
            manual();return false;
        }
        return playing;
    }
}
