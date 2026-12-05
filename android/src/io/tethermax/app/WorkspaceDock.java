package io.tethermax.app;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.function.IntConsumer;

/** Four persistent destinations; preferences and detail routes live above them. */
final class WorkspaceDock extends LinearLayout {
 private final int accent,ink,muted;
 private final boolean dark;
 private final java.util.List<TextView> items=new java.util.ArrayList<>();
 private final boolean expanded;
 WorkspaceDock(Context context,boolean dark,int accent,int ink,int muted,boolean glass,IntConsumer navigate){
  super(context);this.dark=dark;this.accent=accent;this.ink=ink;this.muted=muted;expanded=getResources().getConfiguration().fontScale>1.3f;
  setOrientation(expanded?VERTICAL:HORIZONTAL);setPadding(dp(5),dp(5),dp(5),dp(5));setGravity(Gravity.CENTER_VERTICAL);
  GradientDrawable surface=new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,new int[]{dark?(glass?0xF22E3036:0xFF25272C):(glass?0xF9FFFFFF:Color.WHITE),dark?0xFF25272C:0xFFF0F1F4});surface.setCornerRadius(dp(30));surface.setStroke(dp(1),dark?0xFF45484F:0xFFE0E3E8);setBackground(surface);setElevation(glass?dp(8):0);
  String[] titles={"Bağlantı","Performans","Cihazlar","Analiz"};String[] icons={"ic_connection","ic_performance","ic_devices","ic_analysis"};
  LinearLayout row=this;
  for(int i=0;i<titles.length;i++){
   if(expanded&&i%2==0){row=new LinearLayout(context);row.setOrientation(HORIZONTAL);addView(row,new LayoutParams(-1,-2));}
   final int route=WorkspaceRoutes.PRIMARY[i];TextView item=new TextView(context);item.setText(titles[i]);item.setTextSize(10);item.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));item.setGravity(Gravity.CENTER);item.setPadding(dp(4),dp(9),dp(4),dp(9));item.setMinimumHeight(dp(expanded?48:58));item.setContentDescription(titles[i]);item.setFocusable(true);item.setClickable(true);
   Drawable icon=context.getDrawable(getResources().getIdentifier(icons[i],"drawable",context.getPackageName())).mutate();icon.setBounds(0,0,dp(21),dp(21));if(expanded)item.setCompoundDrawables(icon,null,null,null);else item.setCompoundDrawables(null,icon,null,null);item.setCompoundDrawablePadding(dp(4));
   row.addView(item,new LayoutParams(0,-2,1));items.add(item);item.setOnClickListener(v->navigate.accept(route));
  }
  setActive(0);
 }
 private int dp(int value){return Math.round(value*getResources().getDisplayMetrics().density);}
 void setActive(int page){int group=WorkspaceRoutes.group(page);for(int i=0;i<items.size();i++){
  TextView item=items.get(i);boolean selected=WorkspaceRoutes.PRIMARY[i]==group;item.setSelected(selected);item.setTextColor(selected?ink:muted);item.getCompoundDrawables()[expanded?0:1].setTint(selected?accent:muted);
  GradientDrawable shape=new GradientDrawable();shape.setCornerRadius(dp(25));shape.setColor(selected?(dark?0xFF3D424A:Color.WHITE):Color.TRANSPARENT);if(selected)shape.setStroke(dp(1),dark?0xFF535A65:0xFFE6E9EE);item.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x180066CC),shape,null));
 }}
}
