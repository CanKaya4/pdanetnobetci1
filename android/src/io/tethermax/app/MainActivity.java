package io.tethermax.app;

import android.app.*;
import android.content.*;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.view.*;
import android.widget.*;
import org.json.*;
import io.tethermax.engine.Relay;

public final class MainActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView status;
    private PositionFinder positionFinder;
    private PositionFeedback positionFeedback;
    private TunnelService positionService;
    private android.net.Network positionNetwork;
    private long positionGeneration;
    private Button positionStart,positionStop;
    private TextView positionAvailability,positionState,positionSignal,positionConnection,positionBest;
    private final Runnable positionTick=new Runnable(){@Override public void run(){
        if(positionFinder==null)return;
        if(!visible||selectedPage!=2){stopPosition("Analiz ekranından ayrıldığınız için konum bulma durduruldu.");return;}
        if(TunnelService.instance!=positionService||positionNetwork==null||!positionNetwork.equals(positionService.measurementNetwork())){stopPosition("Hücresel ağ değişti; konumları yeni bir aramada karşılaştırın.");return;}
        String blocked=positionBlockReason(TunnelService.instance);
        if(blocked!=null){stopPosition(blocked);return;}
        renderPosition();handler.postDelayed(this,1000);
    }};
    private void addPositionTest(LinearLayout analysis){
        analysis.addView(text("Telefon için en iyi yeri bul",22,ink));
        analysis.addView(text("Başlatıp telefonu yavaşça farklı yerlere taşıyın. Her yerde en az 15 saniye sabit bekleyin. Sinyal ve bağlantı geri bildirimi canlı yenilenir; en iyi kararlı ölçüm anı işaretlenir. O yeri aklınızda tutun.",14,muted));
        positionStart=action(analysis,"Telefona uygun konum bul",this::startPosition);
        positionStop=action(analysis,"Konum bulmayı durdur",()->stopPosition("Konum bulma durduruldu; bu oturumun en iyi ölçümü korundu."));positionStop.setEnabled(false);
        positionAvailability=text("Motor ve hücresel bağlantı bekleniyor.",13,muted);analysis.addView(positionAvailability);
        positionState=text("Aramayı başlatın; ölçümler hazır oldukça telefonu karşılaştırabilirsiniz.",14,muted);analysis.addView(positionState);
        positionSignal=text("Sinyal · Ölçüm bekleniyor",20,ink);analysis.addView(positionSignal);
        positionConnection=text("Bağlantı · Ölçüm bekleniyor",16,ink);analysis.addView(positionConnection);
        String previous=getSharedPreferences("position",MODE_PRIVATE).getString("finderLast","");
        positionBest=text(previous.length()==0?"Bu oturumda en iyi ölçülen konum · henüz yok":"Son tamamlanan arama\n"+previous,15,accent);analysis.addView(positionBest);
        analysis.addView(text("En fazla 3 dakika, iki sabit hedefe toplam en fazla 120 küçük TCP el sıkışması; mobil veri kullanır. Her 3 saniyede yeni tur. Sinyal modem bildirdiğinde değişir; örneğin yaşı gösterilir. Hız testi ve oyun pingi değildir. Güçlü sinyal, baz istasyonunda boş kapasite olduğu anlamına gelmez.",12,muted));
    }
    private String positionBlockReason(TunnelService service){
        if(service==null||!service.running()||service.measurementNetwork()==null)return "Önce motoru başlatın ve mobil veriyi açın; hücresel bağlantı bekleniyor.";
        if(TunnelService.reducedWork())return "Oyun veya ısı koruması etkin; konum bulmayı oyun bittikten ve telefon soğuduktan sonra başlatın.";
        return null;
    }
    private void refreshPositionEligibility(TunnelService service){
        if(positionStart==null)return;
        String blocked=positionBlockReason(service);
        positionStart.setEnabled(positionFinder==null&&blocked==null);positionStop.setEnabled(positionFinder!=null);
        positionAvailability.setText(blocked==null?positionFinder==null?"Hazır · Başlatınca yalnızca bu ekranda ölçülür.":"Canlı arama açık · ekranı değiştirince durur.":blocked);
    }
    private void startPosition(){
        if(positionFinder!=null||!visible||selectedPage!=2)return;
        final TunnelService service=TunnelService.instance;String blocked=positionBlockReason(service);
        if(blocked!=null){positionAvailability.setText(blocked);return;}
        final android.net.Network selected=service.measurementNetwork();
        final long generation=++positionGeneration,now=SystemClock.elapsedRealtime();
        positionService=service;positionNetwork=selected;
        positionFeedback=new PositionFeedback(now);
        positionFinder=new PositionFinder(selected,positionFeedback,()->{
            if(TunnelService.instance!=service||!selected.equals(service.measurementNetwork()))return "Hücresel ağ değişti; konumları yeni bir aramada karşılaştırın.";
            return positionBlockReason(service);
        },reason->handler.post(()->{if(!isDestroyed()&&generation==positionGeneration&&positionFinder!=null)stopPosition(reason);}),now);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        refreshPositionEligibility(service);renderPosition();positionFinder.start();handler.post(positionTick);
    }
    private ModemHealth.RadioSnapshot positionRadio(){
        TunnelService service=TunnelService.instance;
        if(service!=positionService||service==null||positionNetwork==null||!positionNetwork.equals(service.measurementNetwork()))return ModemHealth.RadioSnapshot.empty();
        ModemHealth health=service.health();
        return health==null?ModemHealth.RadioSnapshot.empty():health.radioSnapshot();
    }
    private void renderPosition(){
        if(positionFeedback==null)return;
        long now=SystemClock.elapsedRealtime();ModemHealth.RadioSnapshot radio=positionRadio();
        PositionFeedback.Signal signal=PositionFeedback.signal(now,radio.level,radio.measuredAt,radio.eventAt);
        PositionFeedback.Snapshot sample=positionFeedback.snapshot(now,signal);PositionFeedback.Window window=sample.current;
        String age=signal.ageMillis<0?"":(signal.measuredTime?" · modem ölçümü ":" · son modem olayı ")+signal.ageMillis/1000+" sn önce"+(signal.measuredTime?"":" (ölçüm zamanı verilmedi)");
        StringBuilder rf=new StringBuilder(signal.ageMillis<0?"Sinyal · Modem verisi bekleniyor":signal.fresh?"Sinyal · "+PositionFeedback.label(signal.grade)+" · Android "+radio.level+"/4":"Sinyal · Ölçüm eski, güncel örnek bekleniyor");
        rf.append(age);
        for(ModemHealth.RadioMeasurement measurement:radio.measurements){
            rf.append('\n').append(measurement.technology);
            if(Double.isFinite(measurement.powerDbm))rf.append(" · ").append("LTE".equals(measurement.technology)?"RSRP ":"NR".equals(measurement.technology)?"SS-RSRP ":"Sinyal ").append(Math.round(measurement.powerDbm)).append(" dBm");
            if(Double.isFinite(measurement.qualityDb))rf.append(" · ").append("NR".equals(measurement.technology)?"SS-RSRQ ":"RSRQ ").append(Math.round(measurement.qualityDb)).append(" dB");
            if(Double.isFinite(measurement.sinrDb))rf.append(" · ").append("NR".equals(measurement.technology)?"SS-SINR ":"RSSNR ").append(Math.round(measurement.sinrDb)).append(" dB");
        }
        positionSignal.setText(rf);positionSignal.setTextColor(signal.fresh?positionColor(signal.grade):muted);
        if(!window.fresh&&sample.connections>0)positionConnection.setText("Bağlantı · Yeni ve iki hedefte de güncel örnek bekleniyor.");
        else if(!window.ready)positionConnection.setText("Bağlantı · İlk örnekler toplanıyor\nSon 15 saniyede "+window.attempts+" deneme; her iki hedef için en az 4 örnek bekleniyor.");
        else positionConnection.setText("Bağlantı · "+PositionFeedback.label(window.grade)+" (TCP ölçüm tahmini"+(signal.fresh?"":", güncel sinyal doğrulanmadı")+")\n"+(Double.isFinite(window.p95Ms)?String.format(java.util.Locale.ROOT,"TCP P95 %.0f ms · Değişim %.0f ms\n",window.p95Ms,window.jitterMs):"Hedeflerden yeterli yanıt alınamadı.\n")+"Başarısız "+window.failed+" / "+window.attempts+" · Son 15 saniye");
        positionConnection.setTextColor(window.ready&&window.fresh?positionColor(window.grade):muted);
        if(sample.best==null)positionBest.setText("Bu oturumda en iyi ölçülen konum · henüz yok\nYeni yerde 15 saniye bekleyin; kararlı bir pencere oluştuğunda otomatik kaydedilir.");
        else {PositionFeedback.Best best=sample.best;positionBest.setText("Bu oturumda en iyi ölçülen konum\n"+duration(best.elapsedMillis)+" anındaki yer · "+PositionFeedback.label(best.grade)+"\n"+String.format(java.util.Locale.ROOT,"TCP P95 %.0f ms · Değişim %.0f ms",best.p95Ms,best.jitterMs)+"\n"+(best.signalFresh?"Sinyal: "+PositionFeedback.label(best.signalGrade):"Güncel sinyal yok; yalnızca bağlantı tahmini"));}
        if(positionFinder!=null)positionState.setText("Telefonu taşıyın, her yerde 15 saniye bekleyin · Kalan "+sample.remainingMillis/1000+" sn · "+sample.connections+" / 120 bağlantı");
    }
    private int positionColor(int grade){return Color.parseColor(grade==4?(dark?"#69D99A":"#16743B"):grade==3?(dark?"#79B5FF":"#0066CC"):grade==2?(dark?"#F4C369":"#936000"):(dark?"#FF9F9F":"#B22424"));}
    private void stopPosition(String reason){
        PositionFinder stopped=positionFinder;if(stopped==null)return;
        stopped.close();renderPosition();positionFinder=null;positionGeneration++;handler.removeCallbacks(positionTick);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);positionState.setText(reason);refreshPositionEligibility(TunnelService.instance);
        if(positionFeedback!=null&&positionFeedback.snapshot(SystemClock.elapsedRealtime(),PositionFeedback.signal(0,-1,0,0)).best!=null){
            String stamp=java.text.DateFormat.getDateTimeInstance().format(new java.util.Date());getSharedPreferences("position",MODE_PRIVATE).edit().putString("finderLast",stamp+"\n"+positionBest.getText()).apply();
        }
    }
    @Override protected void onDestroy(){stopPosition("Konum bulma kapatıldı.");super.onDestroy();}
    private ConnectionView connectionArt;
    private TrafficPlot homePlot;
    private TextView downValue,upValue;
    private TextView smartLinkSummary;
    private Button startButton,stopButton;
    private WorkspaceDock navBar;
    private WorkspaceRoutes routes;
    private TextView pageHeading,pageSubtitle,accessoryStatus;
    private ImageButton backControl,preferencesControl;
    private ScrollView pageScroll;
    private int selectedPage;
    private FrameLayout stage;
    private View welcome;
    private final Runnable dismissWelcome=()->{if(welcome!=null){stage.removeView(welcome);welcome=null;}};
    private boolean animate(){return !TunnelService.reducedWork()&&getSharedPreferences("appearance",MODE_PRIVATE).getInt("motion",1)>0&&android.provider.Settings.Global.getFloat(getContentResolver(),"animator_duration_scale",1)>0;}
    private TextView healthValue,healthAdvice;
    private boolean visible;
    private void refreshHealth(TunnelService service){
        if(selectedPage!=6||healthValue==null)return;
        ModemHealth health=service==null?null:service.health();
        if(health==null){healthValue.setText("Sağlık izlemesi için hücresel motoru başlatın.");healthAdvice.setText("Telefonun vermediği değerler gösterilmez.");return;}
        health.sampleProcess();healthValue.setText(health.summary()+"\n↓ "+bytes(service.downloaded())+" · ↑ "+bytes(service.uploaded()));healthAdvice.setText(health.recommendation());
    }
    private void openSettings(String action,boolean app){
        Intent intent=new Intent(action);if(app)intent.setData(android.net.Uri.parse("package:"+getPackageName()));
        try{startActivity(intent);}catch(ActivityNotFoundException unavailable){startActivity(new Intent(android.provider.Settings.ACTION_SETTINGS));}
    }
    private static String bytes(long value){double v=value;String[] units={"B","KB","MB","GB","TB"};int i=0;while(v>=1000&&i<4){v/=1000;i++;}return String.format(java.util.Locale.getDefault(),"%.2f %s",v,units[i]);}
    private LinearLayout content;
    private final java.util.ArrayList<LinearLayout> cards=new java.util.ArrayList<>();
    private long startedAt;
    private int ink, muted, surface, accent;
    private boolean dark;
    private String shownCode;
    private TextView traffic,homeTraffic;
    private TextView gameAssistStatus;
    private TextView usageSummary;
    private DataShield fallbackUsage;
    private DataShield usageStore(){TunnelService s=TunnelService.instance;return s!=null&&s.dataShield!=null?s.dataShield:fallbackUsage;}
    private void addDataShield(LinearLayout analysis){
        fallbackUsage=new DataShield(this);
        analysis.addView(text("DataShield · aylık bütçe",22,ink));
        usageSummary=text("Sayaç bekleniyor",15,accent);analysis.addView(usageSummary);
        analysis.addView(text("Yalnızca TetherMax relay uygulama verisi. Telefonun diğer uygulamaları ve operatör faturası değildir. Windows sayacıyla toplamayın. UTC takvim ayı; 1 GB = 1 milyar bayt. %80 / %100 uyarıları interneti kesmez. Ani kapanışta son 30 saniye ve telemetri boşlukları eksik kalabilir.",13,muted));
        EditText amount=new EditText(this);amount.setTextColor(ink);amount.setHint("Aylık GB · 0 = uyarı kapalı");amount.setHintTextColor(muted);amount.setInputType(android.text.InputType.TYPE_CLASS_NUMBER|android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);amount.setText(Double.toString(usageStore().budget()/1e9));analysis.addView(amount);
        action(analysis,"Bütçeyi kaydet",()->{
            try{double gb=Double.parseDouble(amount.getText().toString().replace(',','.'));if(!Double.isFinite(gb)||gb<0||gb>1000000)throw new NumberFormatException();
                if(!usageStore().setBudget((long)(gb*1e9))){Toast.makeText(this,"Sayaç kaydı okunamıyor; bütçe kaydedilmedi.",Toast.LENGTH_LONG).show();return;}
                fallbackUsage=new DataShield(this);usageSummary.setText(usageStore().summary());
            }catch(RuntimeException invalid){Toast.makeText(this,"0–1.000.000 GB arasında bir bütçe girin.",Toast.LENGTH_LONG).show();}
        });
    }
    private TextView gameAssistDetails;
    private AlertDialog pairingDialog;
    private TrafficPlot speedPlot,delayPlot;
    private Spinner dns;
    private static final String[] DNS_IDS={"adguard","family","cloudflare","system"};
    private final Button[] modeButtons=new Button[5];
    private static final String[] MODE_DESCRIPTIONS={"Akıllı profil seçimi","Gecikme odaklı öncelikler","Video ve paylaşılan bağlantı","Dengeli kullanım","Aktarım odaklı profil"};
    private static final String[] MODE_IDS={"auto","gaming","streaming","daily","maximum"};
    private static final String[] MODE_LABELS={"Otomatik","Oyun","Film / Dizi","Günlük","Maksimum Hız"};
    private TunnelService sampledService;
    private long sampleAt,lastUp,lastDown,connectedSince;
    private final Runnable refresh = new Runnable() {
        public void run() {
            if(!visible)return;
            status.setText(TunnelService.status+"\n"+(TunnelService.instance==null?"Bağlantı bekleniyor":("Servis süresi · "+duration(SystemClock.elapsedRealtime()-TunnelService.startedAt))));
            TunnelService current=TunnelService.instance;
            refreshTraffic(current);
            refreshHealth(current);
            refreshPositionEligibility(current);
            String code = UsbPairing.pendingCode;
            if (code == null) { shownCode = null; if (pairingDialog != null) { pairingDialog.dismiss(); pairingDialog = null; } }
            if (code != null && !code.equals(shownCode)) {
                shownCode = code;
                if (pairingDialog != null) pairingDialog.dismiss();
                pairingDialog = new AlertDialog.Builder(MainActivity.this).setTitle("Bilgisayara güvenilsin mi?")
                    .setMessage("Windows ekranındaki numara aynı mı?\n\n" + code + "\n\nYalnızca kendiniz başlattığınız eşleştirmeyi onaylayın.")
                    .setPositiveButton("Aynı, güven", (d,w) -> UsbPairing.confirm(code,true))
                    .setNegativeButton("Reddet", (d,w) -> UsbPairing.confirm(code,false))
                    .setOnCancelListener(d -> UsbPairing.confirm(code,false)).create();
                pairingDialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
                pairingDialog.show();
            }
            handler.postDelayed(this, TunnelService.reducedWork()?5000:selectedPage==6?3000:1000);
        }
    };
    private void refreshTraffic(TunnelService current) {
        if(current==null&&sampledService!=null&&fallbackUsage!=null)fallbackUsage=new DataShield(this);
        if(usageSummary!=null)usageSummary.setText(usageStore().summary());
        long now=SystemClock.elapsedRealtime(),up=current==null?0:current.uploaded(),down=current==null?0:current.downloaded();
        float upload=Float.NaN,download=Float.NaN,rtt=Float.NaN,jitter=Float.NaN;
        if(current!=null&&current==sampledService&&now>sampleAt&&up>=lastUp&&down>=lastDown){upload=(up-lastUp)*8f/1000f/(now-sampleAt);download=(down-lastDown)*8f/1000f/(now-sampleAt);}
        sampledService=current;sampleAt=now;lastUp=up;lastDown=down;
        String details="Windows politika onayı / gecikme ölçümü bekleniyor";
        Relay relay=current==null?null:current.currentRelay();
        if(relay!=null){
            if(dns!=null)for(int i=0;i<DNS_IDS.length;i++)if(DNS_IDS[i].equals(relay.dnsProfile())&&dns.getSelectedItemPosition()!=i)dns.setSelection(i);
            if(selectedPage==2&&relay.hostTelemetry!=null&&System.nanoTime()-relay.hostTelemetryNanos<5000000000L){
                try {
                    JSONObject value=new JSONObject(relay.hostTelemetry);
                    String active=value.optString("active","?");
                    details="Windows'ta etkin profil: "+modeLabel(active)+"\nAkış: "+value.optInt("ActiveFlows")+" · Kuyruk P95: "+value.optDouble("QueueP95Ms",0)+" ms";
                    if(!value.isNull("QueryRTTMs")){rtt=(float)value.getDouble("QueryRTTMs");if(!value.isNull("JitterMs"))jitter=(float)value.getDouble("JitterMs");details+="\nHücresel yol gidiş-dönüş: "+rtt+" ms · Jitter: "+(Float.isNaN(jitter)?"—":Float.toString(jitter))+" ms";}
                    if(!value.isNull("ProbeLossPercent"))details+="\nYanıtsız ölçüm turları: %"+value.getDouble("ProbeLossPercent")+" / "+value.optInt("ProbeSamples")+" örnek";
                }catch(JSONException ignored){details="Windows ölçüm kaydı okunamadı";}
            }
        }
        if(relay!=null&&relay.dnsError()!=null)details="DNS-over-HTTPS hatası: "+relay.dnsError()+" · Korumasız DNS’e geçilmedi.\n"+details;
        if(gameAssistStatus!=null)gameAssistStatus.setText(!TunnelService.savedGamingAssist(this)?"Oyun desteği kapalı":relay!=null&&relay.gamingActive()?"Oyun desteği etkin":"Oyun bekleniyor");
        if(gameAssistDetails!=null)gameAssistDetails.setText(current==null?"Motor kapalı":current.gamingStatus());
        if(smartLinkSummary!=null)smartLinkSummary.setText(current==null?"SmartLink · Motor başlatıldığında otomatik izleme açılır":current.smartLinkStatus());
        if(homeTraffic!=null)homeTraffic.setText(TunnelService.status+"\n"+TunnelService.networkInfo+"\nAktarılan toplam · "+bytes(up+down)+"\nProfil · "+modeLabel(TunnelService.savedMode(this))+"\n"+(current==null?"":current.gamingStatus()));
        boolean hostFresh=current!=null&&current.running()&&relay!=null&&relay.hostTelemetry!=null&&System.nanoTime()-relay.hostTelemetryNanos<5000000000L;
        if(connectionArt!=null)connectionArt.setConnected(hostFresh);
        status.setText(current==null?(TunnelService.status.startsWith("Motor başlatılamadı")?"Başlatılamadı":"Motor kapalı"):hostFresh?"Windows bağlı":current.running()?"Windows bekleniyor":"Hazırlanıyor");
        if(accessoryStatus!=null)accessoryStatus.setText(status.getText());
        if(hostFresh){if(connectedSince==0)connectedSince=now;}else connectedSince=0;
        if(selectedPage==3){String selectedMode=TunnelService.savedMode(this);for(int i=0;i<modeButtons.length;i++)if(modeButtons[i]!=null){String label=(MODE_IDS[i].equals(selectedMode)?"✓  ":"")+MODE_LABELS[i];if(!label.contentEquals(modeButtons[i].getText()))modeButtons[i].setText(label);}}
        if(traffic!=null)traffic.setText(TunnelService.networkInfo+"\nYükleme: "+bytes(up)+" · İndirme: "+bytes(down)+"\n"+(Float.isNaN(upload)?"Hız örneği bekleniyor":String.format(java.util.Locale.ROOT,"İndirme %.3f / Yükleme %.3f Mbps",download,upload))+"\n"+details+"\nAktarılan uygulama verisi; operatör faturalandırması değildir.");
        if(downValue!=null){downValue.setText(Float.isNaN(download)?"—":String.format(java.util.Locale.getDefault(),"%.2f",download));upValue.setText(Float.isNaN(upload)?"—":String.format(java.util.Locale.getDefault(),"%.2f",upload));startButton.setEnabled(current==null);stopButton.setEnabled(current!=null);startButton.setVisibility(current==null?View.VISIBLE:View.GONE);stopButton.setVisibility(current!=null?View.VISIBLE:View.GONE);if(selectedPage==0&&!TunnelService.reducedWork())homePlot.add(download,upload);}
        if(selectedPage==2&&!TunnelService.reducedWork()){if(speedPlot!=null)speedPlot.add(download,upload);if(delayPlot!=null)delayPlot.add(rtt,jitter);}
    }
    private static String modeLabel(String id) { for(int i=0;i<MODE_IDS.length;i++)if(MODE_IDS[i].equals(id))return MODE_LABELS[i];return "Bilinmiyor"; }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private TextView text(String value, int size, int color) {
        TextView view = new TextView(this); view.setText(value); view.setTextSize(size); view.setTextColor(color);
        view.setTypeface(Typeface.create("sans-serif",Typeface.NORMAL));view.setIncludeFontPadding(false);view.setLineSpacing(dp(2),1);view.setPadding(0, dp(6), 0, dp(6)); return view;
    }
    private void addDetails(LinearLayout parent,String title,String copy){TextView body=text(copy,13,muted);body.setVisibility(View.GONE);action(parent,title,()->body.setVisibility(body.getVisibility()==View.GONE?View.VISIBLE:View.GONE));parent.addView(body);}
    private LinearLayout card(String title) {
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(16), dp(18), dp(16));
        GradientDrawable bg = new GradientDrawable(); bg.setColor(surface);bg.setStroke(dp(1),dark?0xFF32353B:0xFFE8EAED);bg.setCornerRadius(dp(24)); box.setBackground(bg);box.setElevation(0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2); lp.bottomMargin = dp(16); box.setLayoutParams(lp);
        content.addView(box);cards.add(box);return box;
    }
    private Button action(LinearLayout box, String title, Runnable callback) {
        Button button=new Button(this);button.setText(title);button.setAllCaps(false);button.setTextSize(15);button.setMinHeight(dp(52));button.setMinimumHeight(dp(52));button.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        boolean primary=title.equals("Başlat");button.setTextColor(primary?Color.WHITE:ink);
        GradientDrawable shape=new GradientDrawable();shape.setColor(primary?Color.rgb(0,102,204):surface);shape.setCornerRadius(dp(16));shape.setStroke(dp(1),primary?Color.TRANSPARENT:dark?0xFF32353B:0xFFE8EAED);
        button.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x220066CC),shape,null));button.setElevation(0);button.setStateListAnimator(null);
        button.setOnTouchListener((v,event)->{if(animate()){float scale=event.getAction()==MotionEvent.ACTION_DOWN?0.975f:1f;v.animate().scaleX(scale).scaleY(scale).setDuration(140).start();}return false;});
        button.setOnClickListener(v->{v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);callback.run();});LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(10);box.addView(button,lp);return button;
    }
    private void prepareConnection(Intent intent) {
        if(!intent.getBooleanExtra("prepare_connection",false))return;
        intent.removeExtra("prepare_connection");
        if(TunnelService.instance!=null)return;
        try {PairingStore.get(this);startForegroundService(new Intent(this,TunnelService.class));}
        catch(Exception e){android.util.Log.e("TetherMax","Servis hazırlanamadı",e);}
    }
    @Override protected void onNewIntent(Intent intent){super.onNewIntent(intent);setIntent(intent);prepareConnection(intent);}
    @Override public void onCreate(Bundle saved) {
        boolean preferDark=getSharedPreferences("appearance",MODE_PRIVATE).getBoolean("dark",false);setTheme(preferDark?android.R.style.Theme_Material_NoActionBar:android.R.style.Theme_Material_Light_NoActionBar);
        super.onCreate(saved);
        prepareConnection(getIntent());

        dark = getSharedPreferences("appearance",MODE_PRIVATE).getBoolean("dark",false);
        getWindow().setStatusBarColor(Color.parseColor(dark?"#111214":"#F5F5F7"));getWindow().setNavigationBarColor(Color.parseColor(dark?"#111214":"#F5F5F7"));getWindow().getDecorView().setSystemUiVisibility(dark?0:View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        ink = Color.parseColor(dark ? "#F5F5F7" : "#1D1D1F"); muted = Color.parseColor(dark ? "#A6ABB5" : "#62656D");
        surface = Color.parseColor(dark ? "#1C1D20" : "#FFFFFF"); accent = Color.parseColor(dark ? "#79B5FF" : "#0066CC");
        ScrollView scroll = new ScrollView(this);pageScroll=scroll; scroll.setFillViewport(true); scroll.setBackgroundColor(Color.parseColor(dark ? "#111214" : "#F5F5F7"));
        content = new LinearLayout(this); content.setOrientation(LinearLayout.VERTICAL); content.setPadding(dp(20), dp(12), dp(20), dp(220)); scroll.addView(content);
        pageHeading=text("Bağlantı",36,ink);pageHeading.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));content.addView(pageHeading);
        pageSubtitle=text("Mobil internetin. Kendi kontrolünde.",14,muted);pageSubtitle.setPadding(0,dp(3),0,dp(25));content.addView(pageSubtitle);
        LinearLayout connection=card("");connection.setPadding(0,0,0,0);connection.setBackgroundColor(Color.TRANSPARENT);
        ConnectionHome home=new ConnectionHome(this,dark,ink,muted,surface,accent,this::showPage);connection.addView(home);
        status=home.status;connectionArt=home.artwork;downValue=home.download;upValue=home.upload;homePlot=home.plot;homeTraffic=home.details;smartLinkSummary=home.smartLink;
        LinearLayout pairing = card("EŞLEŞTİRME");
        pairing.addView(text("Anahtar cihazda korunur", 20, ink));
        pairing.addView(text("Windows uygulamasında Bağlan seçeneğini kullanın. İlk bağlantıda iki ekrandaki kısa numarayı karşılaştırın. Sonraki bağlantılarda güvenilen bilgisayar hatırlanır.", 14, muted));
        action(pairing, "Güvenilen bilgisayarları unut", () -> new AlertDialog.Builder(this).setTitle("Eşleştirmeler silinsin mi?").setMessage("Motor duracak; bilgisayarlara yeniden güven onayı gerekecek.").setPositiveButton("Unut", (d,w) -> { stopService(new Intent(this,TunnelService.class)); UsbPairing.forget(this); }).setNegativeButton("Vazgeç",null).show());
        action(pairing,"Güvenilen cihazlar  ↗",()->showPage(4));
        LinearLayout analysis = card("İNTERNET ANALİZİ");
        addPositionTest(analysis);
        addDataShield(analysis);
        traffic = text("Henüz trafik yok", 18, ink); analysis.addView(traffic);
        speedPlot=new TrafficPlot(this,"Mbps",muted);analysis.addView(speedPlot,new LinearLayout.LayoutParams(-1,dp(140)));
        analysis.addView(text("Mavi indirme · gri yükleme. Gerçek örnekler.",12,muted));
        delayPlot=new TrafficPlot(this,"ms",muted);analysis.addView(delayPlot,new LinearLayout.LayoutParams(-1,dp(140)));
        analysis.addView(text("Mavi hücresel UDP yol ölçümü · gri gecikme değişimi. İki hedef DNS filtresinden bağımsız ölçülür; oyun pingi değildir. Adaptif ölçüm Windows'tan açılır; mobil veri kullanır.",12,muted));
        Spinner history=new Spinner(this);history.setAdapter(new ArrayAdapter<String>(this,android.R.layout.simple_spinner_dropdown_item,new String[]{"1 dakika","5 dakika","30 dakika"}));analysis.addView(history);history.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){public void onNothingSelected(AdapterView<?> p){}public void onItemSelected(AdapterView<?> p,View v,int position,long id){int minutes=new int[]{1,5,30}[position];speedPlot.setMinutes(minutes);delayPlot.setMinutes(minutes);}});
        LinearLayout modes=card("TRAFİK PROFİLİ");
        modes.addView(text("SmartLink · otomatik dengeleme",20,ink));
        modes.addView(text("Otomatik profil, yükleme sırasında süren gecikmeyi izler ve gerektiğinde büyük yüklemeleri geçici dengeler. Bağlantı düzeldiğinde koruma kendiliğinden kalkar.",14,muted));
        for(int i=0;i<MODE_IDS.length;i++){final int selected=i;modeButtons[i]=action(modes,MODE_LABELS[i],()->{TunnelService.requestMode(MainActivity.this,MODE_IDS[selected]);refreshTraffic(TunnelService.instance);});modeButtons[i].setContentDescription(MODE_LABELS[i]+". "+MODE_DESCRIPTIONS[i]);}
        Switch assist=new Switch(this);assist.setText("Otomatik oyun desteği");assist.setTextColor(ink);assist.setChecked(TunnelService.savedGamingAssist(this));modes.addView(assist);assist.setOnCheckedChangeListener((button,checked)->{TunnelService.requestGamingAssist(this,checked);refreshTraffic(TunnelService.instance);});
        gameAssistStatus=text("Oyun desteği durumu bekleniyor",14,accent);modes.addView(gameAssistStatus);
        gameAssistDetails=text("Motor bekleniyor",13,muted);gameAssistDetails.setVisibility(View.GONE);action(modes,"Oyun desteği ayrıntıları",()->gameAssistDetails.setVisibility(gameAssistDetails.getVisibility()==View.GONE?View.VISIBLE:View.GONE));modes.addView(gameAssistDetails);
        addDetails(modes,"Nasıl çalışır?","PC'deki seçili oyun veya Oyun profili ile etkinleşir. Büyük TCP yüklemeleri Windows'un güncel ortak yükleme tavanını aynen paylaşır; telefonda ikinci bir yüzde kesintisi uygulanmaz. UDP ve küçük TCP yazmaları bu kuyruğa girmez. Tavan yoksa hız kısıtlanmaz. Oyun seçimi Windows'ta yapılır. Telefonun diğer uygulamalarını kapsamaz.");
        LinearLayout devicesPage=card("CİHAZLAR");devicesPage.addView(text("Güvenilen Windows bilgisayarı",22,ink));devicesPage.addView(text("Windows bağlantısının durumu Ana Sayfa üzerinde gerçek telemetriyle gösterilir. Hotspot cihazları Windows uygulamasından yönetilir; telefonda cihaz başına ölçüm yok.",15,muted));
        action(devicesPage,"Eşleştirme ve güven  ›",()->showPage(1));
        action(devicesPage,"Telefon sağlığı  ›",()->showPage(6));
        LinearLayout scope = card("AYARLAR");
        action(scope,"Güvenilen cihazlar  ↗",()->showPage(4));
        scope.addView(text("DNS filtresi · tüm paylaşılan normal DNS sorguları",18,ink));
        dns=new Spinner(this);dns.setAdapter(new ArrayAdapter<String>(this,android.R.layout.simple_spinner_dropdown_item,new String[]{"AdGuard DoH · reklam / izleyici filtresi","AdGuard Aile DoH","Cloudflare DoH","Özgün DNS"}));
        String savedDns=TunnelService.savedDns(this);for(int i=0;i<DNS_IDS.length;i++)if(DNS_IDS[i].equals(savedDns))dns.setSelection(i);scope.addView(dns);
        dns.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){public void onNothingSelected(AdapterView<?> p){}public void onItemSelected(AdapterView<?> p,View v,int i,long id){TunnelService.requestDns(MainActivity.this,DNS_IDS[i]);}});
        scope.addView(text("Şifreli DNS kullanan uygulamalar bu filtreden ayrı çalışabilir. YouTube reklamlarının tamamı DNS ile engellenmez.",13,muted));
        scope.addView(text("TCP / UDP aktarım motoru", 20, ink));
        action(scope,"Telefon sağlığı  ↗",()->showPage(6));
        scope.addView(text("Ölçümler yalnızca TetherMax aktarımına aittir. Operatör faturalandırması veya oyun performansı için garanti verilmez.", 14, muted));
        action(scope,"Açık / koyu tema",()->{getSharedPreferences("appearance",MODE_PRIVATE).edit().putBoolean("dark",!dark).apply();recreate();});
        Spinner motion=new Spinner(this);motion.setAdapter(new ArrayAdapter<String>(this,android.R.layout.simple_spinner_dropdown_item,new String[]{"Animasyonlar · Kapalı","Animasyonlar · Az","Animasyonlar · Tam"}));motion.setSelection(getSharedPreferences("appearance",MODE_PRIVATE).getInt("motion",1));scope.addView(motion);motion.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){public void onNothingSelected(AdapterView<?> p){}public void onItemSelected(AdapterView<?> p,View v,int i,long id){getSharedPreferences("appearance",MODE_PRIVATE).edit().putInt("motion",i).apply();}});
        Switch glass=new Switch(this);glass.setText("Saydam gezinme alanı");glass.setTextColor(ink);glass.setChecked(getSharedPreferences("appearance",MODE_PRIVATE).getBoolean("glass",true));scope.addView(glass);glass.setOnCheckedChangeListener((b,checked)->{getSharedPreferences("appearance",MODE_PRIVATE).edit().putBoolean("glass",checked).apply();recreate();});
        LinearLayout healthCard=card("Telefon sağlığı");
        healthValue=text("Sağlık verileri bekleniyor",16,ink);healthCard.addView(healthValue);
        healthAdvice=text("",14,muted);healthCard.addView(healthAdvice);
        healthCard.addView(text("CPU yalnızca TetherMax işlemine aittir; çok çekirdekte %100'ü aşabilir. RAM: Java + yerel + paylaşımlı bellek PSS. Pil sıcaklığı CPU sıcaklığı değildir. USB güç kaynağı, veri kanalının kanıtı değildir.",13,muted));
        healthCard.addView(text("Otomatik koruma isteğe bağlı görselleri ve analizi azaltır; mevcut aktarım hızını, DNS'i veya ağ seçimini değiştirmez. Isı normale döndükten 60 saniye sonra geri alınır. Android'in zorunlu termal kapanmasını önleyemez.",13,muted));
        action(healthCard,"Pil ayarlarını aç",()->openSettings("android.intent.action.POWER_USAGE_SUMMARY",false));
        healthCard.addView(text("Samsung: Ayarlar → Pil → Pil koruması → Maksimum. One UI 7 ve sonrasında desteklenen cihazlarda %80/85/90/95 sınırları bulunur. Bu düğme genel pil ekranını açar; şarj sınırını Samsung ayarından seçin. TetherMax şarjı kesmez.",13,muted));
        action(healthCard,"Uygulama pil / arka plan ayarları",()->openSettings(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,true));
        action(healthCard,"Pil optimizasyon listesini aç",()->openSettings(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS,false));
        healthCard.addView(text("Kesinti varsa Samsung Pil → Arka plan kullanım sınırları → Asla uyumayan uygulamalar listesini kontrol edin. Ayarlar sürüme göre değişebilir. Güç tasarrufunu otomatik açmayız.",13,muted));
        if(Build.VERSION.SDK_INT>=33)action(healthCard,"Kritik ısı bildirimlerine izin ver",()->requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},42));
        routes=new WorkspaceRoutes(saved==null?0:saved.getInt("page",0),saved==null?null:saved.getIntArray("routeHistory"));
        LinearLayout actionSlot=new LinearLayout(this);actionSlot.setOrientation(LinearLayout.VERTICAL);
        startButton=action(actionSlot,"Başlat",()->{try{PairingStore.get(this);startForegroundService(new Intent(this,TunnelService.class));}catch(Exception error){error("Güvenli eşleştirme deposu açılamadı. Motor başlatılmadı.");}});
        stopButton=action(actionSlot,"Durdur",()->stopService(new Intent(this,TunnelService.class)));stopButton.setVisibility(View.GONE);
        for(Button control:new Button[]{startButton,stopButton}){control.setMinimumWidth(dp(100));control.setMinWidth(dp(100));control.setMinHeight(dp(44));control.setMinimumHeight(dp(44));LinearLayout.LayoutParams params=(LinearLayout.LayoutParams)control.getLayoutParams();params.topMargin=0;control.setLayoutParams(params);}
        boolean glassEnabled=getSharedPreferences("appearance",MODE_PRIVATE).getBoolean("glass",true);
        WorkspaceFrame workspace=new WorkspaceFrame(this,dark,ink,muted,surface,accent,glassEnabled,scroll,content,actionSlot,this::navigateBack,this::showPage);
        navBar=workspace.dock;backControl=workspace.back;preferencesControl=workspace.preferences;accessoryStatus=workspace.status;
        stage=new FrameLayout(this);stage.addView(workspace);setContentView(stage);
        renderPage(routes.current(),false);
        if(Build.VERSION.SDK_INT>=33)getOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,this::navigateBack);
    }
    private void showPage(int page){renderPage(routes.go(page),true);}
    private void renderPage(int page,boolean transition){if(page!=2)stopPosition("Analiz ekranından ayrıldığınız için konum bulma durduruldu.");selectedPage=page;for(int i=0;i<cards.size();i++)cards.get(i).setVisibility(i==page?View.VISIBLE:View.GONE);navBar.setActive(page);pageHeading.setText(WorkspaceRoutes.title(page));pageSubtitle.setText(WorkspaceRoutes.subtitle(page));backControl.setVisibility(page==1||page==5||page==6?View.VISIBLE:View.GONE);preferencesControl.setSelected(page==5);preferencesControl.setImageTintList(android.content.res.ColorStateList.valueOf(page==5?accent:ink));if(transition&&animate()){cards.get(page).setAlpha(0.3f);cards.get(page).setTranslationY(dp(8));cards.get(page).animate().alpha(1).translationY(0).setDuration(200).start();}else{cards.get(page).setAlpha(1);cards.get(page).setTranslationY(0);}pageScroll.scrollTo(0,0);}
    private void navigateBack(){int page=routes.back();if(page<0)finish();else renderPage(page,true);}
    @SuppressWarnings("deprecation") @Override public void onBackPressed(){navigateBack();}
    private static String duration(long millis){long seconds=millis/1000;return String.format(java.util.Locale.ROOT,"%02d:%02d:%02d",seconds/3600,(seconds/60)%60,seconds%60);}
    @Override protected void onSaveInstanceState(Bundle saved){saved.putInt("page",selectedPage);saved.putIntArray("routeHistory",routes.saveHistory());super.onSaveInstanceState(saved);}
    private void error(String message) { new AlertDialog.Builder(this).setTitle("İşlem tamamlanamadı").setMessage(message).setPositiveButton("Tamam", null).show(); }
    @Override public void onResume() { super.onResume();visible=true; handler.removeCallbacks(refresh);handler.post(refresh); }
    @Override public void onPause() { visible=false;stopPosition("Ekran arka plana geçtiği için konum bulma durduruldu.");sampledService=null;handler.removeCallbacks(refresh);handler.removeCallbacks(dismissWelcome);dismissWelcome.run();if(pairingDialog!=null){pairingDialog.dismiss();pairingDialog=null;shownCode=null;}super.onPause(); }
}
