package io.tethermax.app;
import android.content.Context;
import android.graphics.*;
import android.view.View;

/** Native illustration shared visually with Windows; no polling or animation loop. */
final class ConnectionView extends View {
 private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
 private boolean connected;
 private final boolean dark;
 ConnectionView(Context context,boolean dark){super(context);this.dark=dark;setContentDescription("Telefon ve bilgisayar arasında USB bağlantısı");setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);}
 void setConnected(boolean value){if(connected!=value){connected=value;invalidate();}}
 private void rounded(Canvas c,float x,float y,float w,float h,float radius,int fill,int stroke){
  paint.setStyle(Paint.Style.FILL);paint.setColor(fill);c.drawRoundRect(x,y,x+w,y+h,radius,radius,paint);
  if(stroke!=0){paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(1.8f);paint.setColor(stroke);c.drawRoundRect(x,y,x+w,y+h,radius,radius,paint);}paint.setStyle(Paint.Style.FILL);
 }
 @Override protected void onDraw(Canvas c){super.onDraw(c);float scale=Math.min(getWidth()/320f,getHeight()/216f);if(scale<=0)return;
  int ink=Color.parseColor(dark?"#F5F5F7":"#1D1D1F"),muted=Color.parseColor(dark?"#A6ABB5":"#62656D"),surface=Color.parseColor(dark?"#1C1D20":"#FFFFFF"),haze=Color.parseColor(dark?"#19222F":"#F2F6FC"),edge=Color.parseColor(dark?"#32353B":"#E8EAED"),accent=Color.parseColor(dark?"#79B5FF":"#0066CC");
  c.save();c.translate((getWidth()-320*scale)/2,(getHeight()-216*scale)/2);c.scale(scale,scale);
  paint.setColor(haze);c.drawCircle(160,108,104,paint);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(1);paint.setColor(edge);c.drawCircle(160,108,82,paint);c.drawCircle(160,108,103,paint);
  paint.setStrokeWidth(2);paint.setColor(connected?accent:muted);paint.setPathEffect(new DashPathEffect(new float[]{3,6},0));c.drawLine(119,110,201,110,paint);paint.setPathEffect(null);paint.setStyle(Paint.Style.FILL);
  rounded(c,64,55,62,114,13,surface,ink);rounded(c,70,62,50,99,8,haze,0);rounded(c,85,65,20,4,2,ink,0);
  paint.setColor(muted);paint.setStrokeWidth(2);c.drawLine(87,153,103,153,paint);
  rounded(c,193,68,88,67,9,surface,ink);rounded(c,200,75,74,52,4,haze,0);paint.setColor(ink);c.drawLine(237,136,237,150,paint);c.drawLine(219,151,255,151,paint);
  paint.setColor(surface);c.drawCircle(160,110,19,paint);paint.setStyle(Paint.Style.STROKE);paint.setColor(edge);paint.setStrokeWidth(1);c.drawCircle(160,110,19,paint);
  paint.setColor(connected?accent:muted);paint.setStrokeWidth(1.8f);paint.setStrokeCap(Paint.Cap.ROUND);c.drawLine(160,100,160,120,paint);c.drawLine(155,105,160,100,paint);c.drawLine(165,105,160,100,paint);c.drawLine(160,113,166,109,paint);paint.setStrokeCap(Paint.Cap.BUTT);paint.setStyle(Paint.Style.FILL);
  paint.setColor(muted);paint.setTypeface(Typeface.create("sans-serif",Typeface.NORMAL));paint.setTextSize(10);c.drawText("USB",151,188,paint);c.restore();
 }
}
