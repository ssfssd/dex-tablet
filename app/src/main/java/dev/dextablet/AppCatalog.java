package dev.dextablet;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Base64;
import dev.dextablet.core.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.Collator;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** One USB session, no on-disk app catalog. Bound both wire size and decoded icon size. */
final class AppCatalog {
    static final class App {
        final String id,label;
        final Bitmap icon;
        App(String id,String label,Bitmap icon){this.id=id;this.label=label;this.icon=icon;}
        boolean matches(String term){
            return label.toLowerCase(Locale.ROOT).contains(term)||id.toLowerCase(Locale.ROOT).contains(term);
        }
    }
    final Map<String,App> items=new LinkedHashMap<>();
    private static Bitmap image(String text){
        if(text.isEmpty()||text.length()>16000)return null;
        try{
            byte[] bytes=Base64.decode(text,Base64.NO_WRAP);
            BitmapFactory.Options options=new BitmapFactory.Options();options.inJustDecodeBounds=true;
            BitmapFactory.decodeByteArray(bytes,0,bytes.length,options);
            if(options.outWidth!=48||options.outHeight!=48||!"image/png".equals(options.outMimeType))return null;
            return BitmapFactory.decodeByteArray(bytes,0,bytes.length);
        }catch(IllegalArgumentException bad){return null;}
    }
    void line(String row){
        if(!row.startsWith("DX8\t")||row.length()>18000||items.size()>=2000)return;
        String[] fields=row.split("\t",-1);
        if(fields.length!=4||!StreamOptions.packageName(fields[1])||fields[2].length()>1000)return;
        String name;
        try{
            name=new String(Base64.decode(fields[2],Base64.NO_WRAP),StandardCharsets.UTF_8)
                    .replaceAll("[\\p{Cc}\\p{Cf}]"," ").trim();
        }catch(IllegalArgumentException invalid){return;}
        if(name.isEmpty()||name.length()>160)name=fields[1];
        items.put(fields[1],new App(fields[1],name,image(fields[3])));
    }
    void query(AdbConnection adb,String command)throws IOException{
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(25);
        try(AdbConnection.Stream in=adb.open("shell:"+command)){
            in.readTimeoutMs=10000;
            byte[] buffer=new byte[8192];int count,total=0;
            ByteArrayOutputStream row=new ByteArrayOutputStream();
            while((count=in.read(buffer))>=0){
                if((total+=count)>8*1024*1024||System.nanoTime()>deadline)throw new IOException("앱 목록 응답 제한 초과");
                for(int i=0;i<count;i++){
                    int b=buffer[i]&255;
                    if(b=='\n'){line(row.toString("UTF-8"));row.reset();}
                    else if(b!='\r'&&row.size()<=18000)row.write(b);
                }
            }
            if(row.size()>0)line(row.toString("UTF-8"));
        }
    }
    void fallback(String listing){
        for(String row:listing.split("\n")){
            String[] parts=row.trim().replaceFirst("^\\*\\s+","").split("\\s{2,}");
            if(parts.length<2)continue;
            String id=parts[parts.length-1].trim();
            if(StreamOptions.packageName(id)&&items.size()<2000)
                items.putIfAbsent(id,new App(id,parts[0].trim(),null));
        }
    }
    List<App> sorted(){
        List<App> apps=new ArrayList<>(items.values());
        Collator collator=Collator.getInstance();
        apps.sort((a,b)->collator.compare(a.label,b.label));return apps;
    }
}
