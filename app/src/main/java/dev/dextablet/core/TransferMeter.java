package dev.dextablet.core;

import java.util.Locale;

/** Only estimate a file when its declared size still agrees with its byte count. */
public final class TransferMeter {
    private final long size,start;
    public TransferMeter(long size,long start){this.size=size;this.start=start;}
    private static String amount(double bytes){
        if(bytes<1024)return (long)bytes+" B";
        if(bytes<1048576)return String.format(Locale.ROOT,"%.1f KB",bytes/1024);
        if(bytes<1073741824)return String.format(Locale.ROOT,"%.1f MB",bytes/1048576);
        return String.format(Locale.ROOT,"%.2f GB",bytes/1073741824);
    }
    public String describe(long sent,long now){
        boolean known=size>0&&sent<=size;
        String result=known?(int)(100.0*sent/size)+"%  ·  "+amount(sent)+" / "+amount(size):amount(sent);
        if(now-start<500||sent<=0)return result;
        double rate=1000.0*sent/(now-start);
        result+="  ·  "+amount(rate)+"/s";
        if(known&&sent<size){
            long sec=(long)Math.ceil((size-sent)/rate);
            String rest=sec<60?sec+"초":sec<3600?(sec/60)+"분 "+(sec%60)+"초":(sec/3600)+"시간 "+(sec/60%60)+"분";
            result+="  ·  약 "+rest+" 남음";
        }
        return result;
    }
}
