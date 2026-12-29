package dev.dextablet.core;

/** A USB permission grant is not consent to replace settings. Commit only a resolved choice. */
public final class ProfileChoice {
    private String resolved;
    public boolean accepted(String key){return key!=null&&key.equals(resolved);}
    public boolean needsChoice(String key,boolean saved){return key!=null&&saved&&!accepted(key);}
    public void accept(String key){resolved=key;}
}
