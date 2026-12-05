package io.tethermax.app;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.*;
import android.widget.*;
import java.util.function.IntConsumer;

/** Shared chrome: top preferences, floating connection accessory, four-tab dock. */
final class WorkspaceFrame extends FrameLayout {
 final WorkspaceDock dock;
 final ImageButton back,preferences;
 final TextView status;
 private final int ink,surface;
 WorkspaceFrame(Context context,boolean dark,int ink,int muted,int surface,int accent,boolean glass,ScrollView scroll,LinearLayout content,View controls,Runnable goBack,IntConsumer navigate){
  super(context);this.ink=ink;this.surface=surface;setBackgroundColor(dark?0xFF111214:0xFFF5F5F7);
  LinearLayout column=new LinearLayout(context);column.setOrientation(LinearLayout.VERTICAL);
  LinearLayout toolbar=new LinearLayout(context);toolbar.setGravity(Gravity.CENTER_VERTICAL);toolbar.setPadding(dp(16),dp(10),dp(16),dp(6));
  back=icon("ic_back","Geri");back.setOnClickListener(v->goBack.run());toolbar.addView(back,new LinearLayout.LayoutParams(dp(44),dp(44)));
  TextView wordmark=text("TetherMax",20,ink);wordmark.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));wordmark.setPadding(dp(4),0,0,0);toolbar.addView(wordmark,new LinearLayout.LayoutParams(0,-2,1));
  preferences=icon("ic_settings","Ayarlar");preferences.setOnClickListener(v->navigate.accept(5));toolbar.addView(preferences,new LinearLayout.LayoutParams(dp(44),dp(44)));column.addView(toolbar);
  column.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));addView(column,new LayoutParams(-1,-1));
  LinearLayout floating=new LinearLayout(context);floating.setOrientation(LinearLayout.VERTICAL);
  LinearLayout accessory=new LinearLayout(context);accessory.setGravity(Gravity.CENTER_VERTICAL);accessory.setPadding(dp(16),dp(10),dp(10),dp(10));GradientDrawable accessoryBg=new GradientDrawable();accessoryBg.setColor(surface);accessoryBg.setCornerRadius(dp(25));accessoryBg.setStroke(dp(1),dark?0xFF32353B:0xFFE5E7EB);accessory.setBackground(accessoryBg);
  LinearLayout copy=new LinearLayout(context);copy.setOrientation(LinearLayout.VERTICAL);status=text("Motor kapalı",13,ink);status.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));copy.addView(status);copy.addView(text("USB bağlantı merkezi",10,muted));accessory.addView(copy,new LinearLayout.LayoutParams(0,-2,1));accessory.addView(controls,new LinearLayout.LayoutParams(-2,-2));
  LinearLayout.LayoutParams accessoryParams=new LinearLayout.LayoutParams(-1,-2);accessoryParams.bottomMargin=dp(10);floating.addView(accessory,accessoryParams);
  dock=new WorkspaceDock(context,dark,accent,ink,muted,glass,navigate);floating.addView(dock);
  LayoutParams dockParams=new LayoutParams(-1,-2,Gravity.BOTTOM);dockParams.setMargins(dp(16),0,dp(16),dp(12));addView(floating,dockParams);
  floating.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{int bottom=b-t+dp(32);if(content.getPaddingBottom()!=bottom)content.setPadding(content.getPaddingLeft(),content.getPaddingTop(),content.getPaddingRight(),bottom);});
  setOnApplyWindowInsetsListener((v,insets)->{if(Build.VERSION.SDK_INT>=30){android.graphics.Insets safe=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());v.setPadding(safe.left,safe.top,safe.right,safe.bottom);}else applyLegacyInsets(v,insets);return insets;});
 }
 @SuppressWarnings("deprecation") private static void applyLegacyInsets(View v,WindowInsets insets){v.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());}
 private int dp(int value){return Math.round(value*getResources().getDisplayMetrics().density);}
 private TextView text(String value,int size,int color){TextView text=new TextView(getContext());text.setText(value);text.setTextSize(size);text.setTextColor(color);text.setTypeface(Typeface.create("sans-serif",Typeface.NORMAL));text.setIncludeFontPadding(false);text.setPadding(0,dp(5),0,dp(5));return text;}
 private ImageButton icon(String resource,String label){ImageButton button=new ImageButton(getContext());button.setImageResource(getResources().getIdentifier(resource,"drawable",getContext().getPackageName()));button.setImageTintList(ColorStateList.valueOf(ink));button.setPadding(dp(12),dp(12),dp(12),dp(12));button.setContentDescription(label);GradientDrawable shape=new GradientDrawable();shape.setColor(surface);shape.setCornerRadius(dp(22));button.setBackground(new android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(0x180066CC),shape,null));return button;}
}
