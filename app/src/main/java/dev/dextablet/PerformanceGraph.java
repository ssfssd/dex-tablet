package dev.dextablet;

import android.content.Context;
import android.graphics.*;
import android.view.View;
import java.util.Locale;

/** Four independent scales keep frame gaps visible next to a high display rate. */
final class PerformanceGraph extends View {
    private static final int[] COLORS={0xff60e5ca,0xff9fbfff,0xffffc77f,0xffff9eb0};
    private static final int[] INDEX={1,3,2,4};
    private static final String[] NAMES={"표시 FPS","간격 ms","Mbps","디코딩 ms"};
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float dp;
    private float[][] series={};
    PerformanceGraph(Context context){
        super(context);dp=getResources().getDisplayMetrics().density;paint.setTextSize(dp*11);
        setBackgroundColor(0xd0101722);
    }
    void update(float[][] samples){series=samples;invalidate();}
    @Override protected void onDraw(Canvas canvas){
        if(series.length==0)return;
        float row=getHeight()/4f;
        for(int i=0;i<4;i++){
            int col=INDEX[i];float peak=1;
            for(float[] point:series)peak=Math.max(peak,point[col]);
            float bottom=(i+1)*row-3*dp;
            paint.setColor(COLORS[i]);paint.setStrokeWidth(1.35f*dp);
            canvas.drawText(String.format(Locale.KOREA,"%s %.1f",NAMES[i],series[series.length-1][col]),
                    9*dp,bottom-row*.24f,paint);
            float step=(getWidth()-124*dp)/59f,lastX=0,lastY=0;
            for(int n=0;n<series.length;n++){
                float x=getWidth()-8*dp-(series.length-1-n)*step;
                float y=bottom-(row-6*dp)*series[n][col]/peak;
                if(n>0)canvas.drawLine(lastX,lastY,x,y,paint);
                lastX=x;lastY=y;
            }
            canvas.drawCircle(lastX,lastY,2*dp,paint);
        }
    }
}
