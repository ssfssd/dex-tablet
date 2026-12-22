package dev.dextablet.core;

/** Only changes made during this foreground interval are eligible. No disk storage. */
public final class ClipSync {
    private String lastPhone,lastLocal;
    // Several copies can occur during one USB round trip. Bound retained foreground history.
    private final java.util.ArrayDeque<String> pending=new java.util.ArrayDeque<>();
    public void pause(){lastPhone=lastLocal=null;pending.clear();}
    public boolean send(String text,boolean sensitive){
        if(sensitive||text==null||text.isEmpty()||text.equals(lastLocal))return false;
        if(pending.size()==8)pending.removeFirst();
        pending.addLast(text);lastLocal=text;return true;
    }
    public boolean receive(String text){
        if(text==null||text.equals(lastPhone))return false;
        boolean first=lastPhone==null;lastPhone=text;
        if(pending.contains(text)){
            while(!pending.removeFirst().equals(text)){/* retire earlier acknowledgements */}
            return false;
        }
        if(first||text.isEmpty()||text.equals(lastLocal))return false;
        pending.clear();
        lastLocal=text;return true;
    }
}
