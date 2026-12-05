package io.tethermax.app;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import java.util.function.IntConsumer;

/** The actual home content, separate from Activity navigation and transport. */
final class ConnectionHome extends LinearLayout {
 final TextView status,download,upload,details,smartLink;
 final ConnectionView artwork;
 final TrafficPlot plot;
 private final boolean dark;
 private final int ink,muted,surface,accent;
 ConnectionHome(Context c,boolean dark,int ink,int muted,int surface,int accent,IntConsumer navigate){
  super(c);this.dark=dark;this.ink=ink;this.muted=muted;this.surface=surface;this.accent=accent;setOrientation(VERTICAL);
  LinearLayout hero=surface();hero.setGravity(Gravity.CENTER_HORIZONTAL);
  TextView eyebrow=text("DOĞRUDAN USB",10,muted);eyebrow.setLetterSpacing(0.15f);hero.addView(eyebrow);
  artwork=new ConnectionView(c,dark);hero.addView(artwork,new LayoutParams(-1,dp(156)));
  status=text("Motor kapalı",27,ink);status.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));status.setGravity(Gravity.CENTER);hero.addView(status);
  TextView path=text("Telefon  ·  USB  ·  Windows",12,muted);path.setGravity(Gravity.CENTER);hero.addView(path);
  smartLink=text("SmartLink · Bağlantı bekleniyor",13,accent);smartLink.setGravity(Gravity.CENTER);hero.addView(smartLink);
  LinearLayout metrics=surface();LinearLayout row=new LinearLayout(c);boolean stack=getResources().getConfiguration().fontScale>1.3f;row.setOrientation(stack?VERTICAL:HORIZONTAL);
  TextView[] values=new TextView[2];for(int i=0;i<2;i++){LinearLayout metric=new LinearLayout(c);metric.setOrientation(VERTICAL);metric.setPadding(dp(i==0?0:12),0,0,0);metric.addView(text(i==0?"↓ İndirme":"↑ Yükleme",12,muted));TextView value=text("—",34,ink);value.setFontFeatureSettings("tnum");value.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));metric.addView(value);metric.addView(text("Mbps",11,muted));values[i]=value;row.addView(metric,stack?new LayoutParams(-1,-2):new LayoutParams(0,-2,1));}download=values[0];upload=values[1];metrics.addView(row);
  LinearLayout traffic=surface();LinearLayout trafficHeader=new LinearLayout(c);trafficHeader.setGravity(Gravity.CENTER_VERTICAL);TextView label=text("Canlı trafik",17,ink);label.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));trafficHeader.addView(label,new LayoutParams(0,-2,1));TextView more=text("Analiz  ›",12,accent);more.setPadding(dp(10),dp(12),0,dp(12));more.setMinimumHeight(dp(44));more.setFocusable(true);more.setOnClickListener(v->navigate.accept(2));trafficHeader.addView(more);traffic.addView(trafficHeader);
  plot=new TrafficPlot(c,"Mbps",muted);traffic.addView(plot,new LayoutParams(-1,dp(130)));
  LinearLayout links=surface();link(links,"Telefon ve eşleştirme",()->navigate.accept(4));divider(links);details=text("Windows istemcisi bekleniyor",13,muted);details.setVisibility(GONE);link(links,"Bağlantı ayrıntıları",()->details.setVisibility(details.getVisibility()==GONE?VISIBLE:GONE));links.addView(details);
 }
 private int dp(int v){return Math.round(v*getResources().getDisplayMetrics().density);}
 private TextView text(String label,int size,int color){TextView v=new TextView(getContext());v.setText(label);v.setTextSize(size);v.setTextColor(color);v.setTypeface(Typeface.create("sans-serif",Typeface.NORMAL));v.setIncludeFontPadding(false);v.setPadding(0,dp(5),0,dp(5));return v;}
 private LinearLayout surface(){LinearLayout panel=new LinearLayout(getContext());panel.setOrientation(VERTICAL);panel.setPadding(dp(22),dp(20),dp(22),dp(20));GradientDrawable bg=new GradientDrawable();bg.setColor(surface);bg.setCornerRadius(dp(28));panel.setBackground(bg);LayoutParams p=new LayoutParams(-1,-2);p.bottomMargin=dp(18);addView(panel,p);return panel;}
 private void divider(LinearLayout parent){View line=new View(getContext());line.setBackgroundColor(dark?0xFF32353B:0xFFE8EAED);parent.addView(line,new LayoutParams(-1,dp(1)));}
 private void link(LinearLayout parent,String title,Runnable action){TextView link=text(title+"  ›",15,ink);link.setGravity(Gravity.CENTER_VERTICAL);link.setMinimumHeight(dp(52));link.setFocusable(true);link.setClickable(true);link.setOnClickListener(v->action.run());parent.addView(link,new LayoutParams(-1,-2));}
}
