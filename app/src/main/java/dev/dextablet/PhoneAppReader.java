package dev.dextablet;

import android.content.*;
import android.content.pm.*;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.os.Looper;
import android.util.Base64;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Runs only as a short-lived app_process on the authorized Galaxy. Does not install a package. */
public final class PhoneAppReader {
    private PhoneAppReader(){}
    private static String icon(PackageManager pm,ResolveInfo entry){
        Bitmap image=null;
        try{
            Drawable drawable=entry.loadIcon(pm);
            if(drawable==null)return "";
            image=Bitmap.createBitmap(48,48,Bitmap.Config.ARGB_8888);
            drawable.setBounds(0,0,48,48);drawable.draw(new Canvas(image));
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            if(!image.compress(Bitmap.CompressFormat.PNG,100,out)||out.size()>12000)return "";
            return Base64.encodeToString(out.toByteArray(),Base64.NO_WRAP);
        }catch(RuntimeException ignored){return "";}
        finally{if(image!=null)image.recycle();}
    }
    public static void main(String[] args)throws Exception{
        Looper.prepareMainLooper();
        Class<?> activityThread=Class.forName("android.app.ActivityThread");
        Object thread=activityThread.getMethod("systemMain").invoke(null);
        Context system=(Context)activityThread.getMethod("getSystemContext").invoke(thread);
        PackageManager pm=system.getPackageManager();
        Intent query=new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        Set<String> seen=new HashSet<>();
        int bytes=0;
        for(ResolveInfo info:pm.queryIntentActivities(query,0)){
            if(info.activityInfo==null)continue;
            String id=info.activityInfo.packageName;
            if(!seen.add(id))continue;
            if(seen.size()>2000)break;
            String name=id;
            try{
                CharSequence value=info.loadLabel(pm);
                if(value!=null&&value.length()>0&&value.length()<=160)name=value.toString();
            }catch(RuntimeException ignored){}
            String encoded=Base64.encodeToString(name.getBytes(StandardCharsets.UTF_8),Base64.NO_WRAP);
            String png=bytes<5*1024*1024?icon(pm,info):"";bytes+=png.length();
            System.out.println("DX8\t"+id+"\t"+encoded+"\t"+png);
        }
        System.out.flush();
    }
}
