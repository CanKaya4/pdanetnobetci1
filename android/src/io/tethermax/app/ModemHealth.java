package io.tethermax.app;

import android.app.*;
import android.content.*;
import android.os.*;
import android.telephony.*;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Passive service-owned telemetry. No scans, probes, routing or charging writes. */
final class ModemHealth implements AutoCloseable {
    private final TunnelService service;
    private final PowerManager power;
    private final GuardianPolicy policy = new GuardianPolicy();
    volatile boolean reduced, interactive, charging, usbPower;
    volatile int battery = -1, thermal = -1, batteryHealth = BatteryManager.BATTERY_HEALTH_UNKNOWN;
    volatile float batteryC = Float.NaN;
    volatile long connectedAt, reconnects, sampleAt;
    volatile double cpu = Double.NaN;
    volatile int pssKb = -1;
    volatile String signal = "Sinyal bilgisi bekleniyor", radio = "Radyo türü verilmedi";
    volatile long signalAt;
    private volatile long signalMeasuredAt;
    volatile int signalLevel=-1;
    /** Numeric radio values only; no cell, subscriber, network operator or location identifiers. */
    static final class RadioMeasurement {
        final String technology;
        final double powerDbm,qualityDb,sinrDb;
        RadioMeasurement(String technology,double powerDbm,double qualityDb,double sinrDb){this.technology=technology;this.powerDbm=powerDbm;this.qualityDb=qualityDb;this.sinrDb=sinrDb;}
    }
    static final class RadioSnapshot {
        final int level;
        final long measuredAt,eventAt;
        final List<RadioMeasurement> measurements;
        RadioSnapshot(int level,long measuredAt,long eventAt,List<RadioMeasurement> measurements){
            this.level=level;this.measuredAt=measuredAt;this.eventAt=eventAt;
            this.measurements=Collections.unmodifiableList(new ArrayList<>(measurements));
        }
        static RadioSnapshot empty(){return new RadioSnapshot(-1,0,0,Collections.emptyList());}
    }
    private volatile RadioSnapshot radioSample=RadioSnapshot.empty();
    RadioSnapshot radioSnapshot(){return radioSample;}
    private volatile boolean closed;
    private boolean connected, receiverRegistered;
    private long previousCpu, previousAt, lastMemory;
    private TelephonyManager telephony;
    private Signals signals;
    @SuppressWarnings("deprecation") // Required for the supported Android 8-11 fallback.
    private PhoneStateListener legacy;
    private int signalGeneration;
    private boolean warned;
    private ThermalRegistration thermalRegistration;
    // Keep references to API 29 listener types out of the API 26 constructor.
    private final class ThermalRegistration implements AutoCloseable {
        private final PowerManager.OnThermalStatusChangedListener listener=value->{thermal=value;adapt();};
        ThermalRegistration(){thermal=power.getCurrentThermalStatus();power.addThermalStatusListener(listener);}
        @Override public void close(){power.removeThermalStatusListener(listener);}
    }
    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if(closed)return;
            if("android.intent.action.ACTION_DEFAULT_DATA_SUBSCRIPTION_CHANGED".equals(intent.getAction()))registerSignal();
            interactive = power.isInteractive();
            if (Intent.ACTION_BATTERY_CHANGED.equals(intent.getAction())) {
                int level=intent.getIntExtra(BatteryManager.EXTRA_LEVEL,-1), scale=intent.getIntExtra(BatteryManager.EXTRA_SCALE,-1);
                battery=level>=0&&scale>0?Math.round(level*100f/scale):-1;
                batteryC=intent.hasExtra(BatteryManager.EXTRA_TEMPERATURE)?intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE,0)/10f:Float.NaN;
                int state=intent.getIntExtra(BatteryManager.EXTRA_STATUS,-1);
                charging=state==BatteryManager.BATTERY_STATUS_CHARGING||state==BatteryManager.BATTERY_STATUS_FULL;
                usbPower=(intent.getIntExtra(BatteryManager.EXTRA_PLUGGED,0)&BatteryManager.BATTERY_PLUGGED_USB)!=0;
                batteryHealth=intent.getIntExtra(BatteryManager.EXTRA_HEALTH,BatteryManager.BATTERY_HEALTH_UNKNOWN);
            }
            adapt(); service.schedulePowerCheck();
        }
    };
    ModemHealth(TunnelService service) { this.service=service; power=service.getSystemService(PowerManager.class); }
    void start() {
        if(closed||receiverRegistered)return;
        interactive=power.isInteractive();
        IntentFilter filter=new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
        filter.addAction(Intent.ACTION_SCREEN_ON); filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction("android.intent.action.ACTION_DEFAULT_DATA_SUBSCRIPTION_CHANGED");
        if(Build.VERSION.SDK_INT>=33)service.registerReceiver(receiver,filter,Context.RECEIVER_NOT_EXPORTED);
        else service.registerReceiver(receiver,filter);
        receiverRegistered=true;
        if(Build.VERSION.SDK_INT>=29) {
            try { thermalRegistration=new ThermalRegistration(); }
            catch(RuntimeException unavailable) { thermal=-1; }
        }
        registerSignal(); adapt();
    }
    // Re-register on default data SIM changes without reading subscriber identifiers.
    @SuppressWarnings("deprecation")
    synchronized void registerSignal() {
        if(closed)return;
        unregisterSignal(); signal="Sinyal bilgisi bekleniyor"; signalAt=0;signalMeasuredAt=0;signalLevel=-1; radio="Radyo türü verilmedi";
        final int generation=signalGeneration;
        try {
            TelephonyManager base=service.getSystemService(TelephonyManager.class);
            if(base==null)throw new IllegalStateException("Telephony unavailable");
            int sub=SubscriptionManager.getDefaultDataSubscriptionId();
            telephony=SubscriptionManager.isValidSubscriptionId(sub)?base.createForSubscriptionId(sub):base;
            // This listener needs no phone-state/location permission. Keep it isolated
            // from display/service/cell-identity listeners with different permission rules.
            if(Build.VERSION.SDK_INT>=31) { signals=new Signals(generation); telephony.registerTelephonyCallback(service.getMainExecutor(),signals); }
            else { legacy=new PhoneStateListener(){@Override public void onSignalStrengthsChanged(SignalStrength s){readSignal(s,generation);}};telephony.listen(legacy,PhoneStateListener.LISTEN_SIGNAL_STRENGTHS); }
        } catch(RuntimeException unavailable) { unregisterSignal();signal="Sinyal bilgisi bu cihazda erişilemiyor"; }
    }
    @SuppressWarnings("deprecation")
    private synchronized void unregisterSignal() {
        signalGeneration++; // Already queued callbacks from an old SIM/session are ignored.
        radioSample=RadioSnapshot.empty();
        if(telephony!=null)try {
            if(Build.VERSION.SDK_INT>=31&&signals!=null)telephony.unregisterTelephonyCallback(signals);
            if(legacy!=null)telephony.listen(legacy,PhoneStateListener.LISTEN_NONE);
        } catch(RuntimeException ignored) { }
        signals=null;legacy=null;telephony=null;
    }
    private final class Signals extends TelephonyCallback implements TelephonyCallback.SignalStrengthsListener {
        private final int generation;
        Signals(int generation){this.generation=generation;}
        @Override public void onSignalStrengthsChanged(SignalStrength s) { readSignal(s,generation); }
    }
    private synchronized void readSignal(SignalStrength strength,int generation) {
        if(closed||generation!=signalGeneration||strength==null)return;
        long now=SystemClock.elapsedRealtime(), measuredAt=0;
        try {
            if(Build.VERSION.SDK_INT>=30) {
                long timestamp=strength.getTimestampMillis();
                // An inconsistent modem clock must not become a fresh callback-
                // time sample. Retain the last valid observation and its age.
                if(timestamp>now)return;
                if(timestamp>0)measuredAt=timestamp;
            }
            // A modem may deliver an older cached report after a more recent one.
            if(measuredAt>0&&signalMeasuredAt>measuredAt)return;
            StringBuilder result=new StringBuilder("Seviye ").append(strength.getLevel()).append("/4");
            List<RadioMeasurement> measurements=new ArrayList<>();
            int count=0; boolean lte=false,nr=false,other=false;
            if(Build.VERSION.SDK_INT>=29)for(CellSignalStrength cell:strength.getCellSignalStrengths()) {
                if(cell==null)continue;
                StringBuilder values=new StringBuilder();
                String name;
                if(cell instanceof CellSignalStrengthLte) {
                    CellSignalStrengthLte c=(CellSignalStrengthLte)cell;
                    appendMetric(values,"RSRP",c.getRsrp(),-140,-43,"dBm");
                    appendMetric(values,"RSRQ",c.getRsrq(),-34,3,"dB");
                    // The public getRssnr() API reports whole dB, not tenths of dB.
                    appendMetric(values,"RSSNR",c.getRssnr(),-20,30,"dB");
                    name="LTE";
                    if(values.length()>0){lte=true;measurements.add(new RadioMeasurement("LTE",metric(c.getRsrp(),-140,-43),metric(c.getRsrq(),-34,3),metric(c.getRssnr(),-20,30)));}
                } else if(cell instanceof CellSignalStrengthNr) {
                    CellSignalStrengthNr c=(CellSignalStrengthNr)cell;
                    appendMetric(values,"SS-RSRP",c.getSsRsrp(),-156,-31,"dBm");
                    appendMetric(values,"SS-RSRQ",c.getSsRsrq(),-43,20,"dB");
                    appendMetric(values,"SS-SINR",c.getSsSinr(),-23,40,"dB");
                    name="NR";
                    if(values.length()>0){nr=true;measurements.add(new RadioMeasurement("NR",metric(c.getSsRsrp(),-156,-31),metric(c.getSsRsrq(),-43,20),metric(c.getSsSinr(),-23,40)));}
                } else {
                    appendMetric(values,"Sinyal",cell.getDbm(),-160,-1,"dBm");
                    name=cell instanceof CellSignalStrengthGsm?"GSM":cell instanceof CellSignalStrengthWcdma?"WCDMA":cell instanceof CellSignalStrengthCdma?"CDMA":cell instanceof CellSignalStrengthTdscdma?"TD-SCDMA":"Hücresel";
                    if(values.length()>0){other=true;measurements.add(new RadioMeasurement(name,metric(cell.getDbm(),-160,-1),Double.NaN,Double.NaN));}
                }
                if(values.length()>0){result.append('\n').append(name).append(" · ").append(values);count++;}
            }
            if(Build.VERSION.SDK_INT>=29&&count==0) {
                signal="Modem geçerli sinyal ölçümü vermedi";signalLevel=-1;radio="Radyo ölçümü verilmedi";
            } else {
                signal=result.toString();signalLevel=strength.getLevel();
                radio=lte&&nr?"4G LTE + 5G NR ölçümü":nr?"5G NR ölçümü":lte?"4G LTE ölçümü":other?"Diğer hücresel radyo ölçümü":"Radyo ayrıntısı Android 10 ve üzerinde verilir";
            }
            signalMeasuredAt=measuredAt;signalAt=now;
            radioSample=new RadioSnapshot(signalLevel,measuredAt,now,measurements);
        } catch(RuntimeException unavailable) {
            // An optional diagnostic must never crash the transfer service.
            signal="Sinyal ölçümü okunamadı";signalLevel=-1;signalAt=0;signalMeasuredAt=0;radio="Radyo ölçümü verilmedi";
            radioSample=RadioSnapshot.empty();
        }
    }
    private static void appendMetric(StringBuilder result,String name,int value,int minimum,int maximum,String unit) {
        if(value==CellInfo.UNAVAILABLE||value<minimum||value>maximum)return;
        if(result.length()>0)result.append(" · ");
        result.append(name).append(' ').append(value).append(' ').append(unit);
    }
    private static double metric(int value,int minimum,int maximum){return value==CellInfo.UNAVAILABLE||value<minimum||value>maximum?Double.NaN:value;}
    private boolean signalFresh(long now) {
        long reference=signalMeasuredAt>0?signalMeasuredAt:signalAt;
        return reference>0&&now>=reference&&now-reference<60000;
    }
    private String signalAge() {
        if(signalAt==0)return "";
        long now=SystemClock.elapsedRealtime();
        if(signalMeasuredAt>0)return " · ölçüm "+Math.max(0,(now-signalMeasuredAt)/1000)+" sn önce"+(signalFresh(now)?"":" · eski ölçüm");
        return " · olay "+Math.max(0,(now-signalAt)/1000)+" sn önce (modem ölçüm zamanı verilmedi)";
    }
    private void adapt() {
        if(closed)return;
        reduced=policy.update(SystemClock.elapsedRealtime(),thermal,batteryC);
        boolean critical=thermal>=PowerManager.THERMAL_STATUS_CRITICAL;
        if(critical&&!warned) try {
            NotificationManager manager=service.getSystemService(NotificationManager.class);
            manager.createNotificationChannel(new NotificationChannel("thermal","Kritik sıcaklık",NotificationManager.IMPORTANCE_HIGH));
            PendingIntent open=PendingIntent.getActivity(service,2,new Intent(service,MainActivity.class),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
            manager.notify(2,new Notification.Builder(service,"thermal").setSmallIcon(service.getResources().getIdentifier("tethermax_notification","drawable",service.getPackageName())).setContentTitle("Telefon kritik sıcaklık bildiriyor").setContentText("Havalandırmayı artırın; gerekirse aktarımı elle durdurun.").setContentIntent(open).setAutoCancel(true).build());
        } catch(RuntimeException unavailable) { /* Dashboard still reports the critical state. */ }
        if(!critical&&warned)try{service.getSystemService(NotificationManager.class).cancel(2);}catch(RuntimeException ignored){}
        warned=critical;
    }
    void heartbeat(boolean fresh) {
        if(fresh&&!connected) { if(connectedAt!=0)reconnects++; connectedAt=SystemClock.elapsedRealtime(); }
        connected=fresh; adapt();
    }
    boolean connected(){return connected;}
    long connectionMillis(){return connected?SystemClock.elapsedRealtime()-connectedAt:0;}
    // Called only by a visible dashboard, at most once per 15/30 seconds.
    void sampleProcess() {
        long now=SystemClock.elapsedRealtime(),interval=reduced?30000:15000;
        if(now-sampleAt<interval)return;
        long cpuNow=android.os.Process.getElapsedCpuTime();
        cpu=previousAt==0?Double.NaN:GuardianPolicy.cpuPercent(cpuNow-previousCpu,now-previousAt);
        previousCpu=cpuNow;previousAt=now;sampleAt=now;
        if(now-lastMemory>=interval){Debug.MemoryInfo memory=new Debug.MemoryInfo();Debug.getMemoryInfo(memory);pssKb=memory.getTotalPss();lastMemory=now;}
    }
    String thermalLabel() { String[] labels={"Normal","Hafif","Orta","Yüksek","Kritik","Acil","Kapanma eşiği"};return thermal>=0&&thermal<labels.length?labels[thermal]:"Desteklenmiyor"; }
    String recommendation() {
        StringBuilder s=new StringBuilder();
        if(reduced)s.append("Isı koruması: animasyon ve isteğe bağlı analiz azaltıldı.\n");
        if(thermal>=4)s.append("Kritik ısı: telefonu havalandırın; Android aktarımı sınırlayabilir.\n");
        if(usbPower&&battery>=80)s.append("Uzun USB kullanımı: Samsung Pil koruması → Maksimum sınırını değerlendirin.\n");
        if(!power.isIgnoringBatteryOptimizations(service.getPackageName()))s.append("Kesinti yaşanırsa uygulama pil ayarlarını ve Samsung uyku listesini inceleyin.\n");
        if(power.isPowerSaveMode())s.append("Sistem güç tasarrufu açık; arka plan ağını kısıtlayabilir.\n");
        if(signalLevel>=0&&signalLevel<=1&&signalFresh(SystemClock.elapsedRealtime()))s.append("Sinyal zayıf: telefonu havalandırılan, daha iyi çeken bir konuma koyun. Mevcut trafik profili korunuyor.\n");
        s.append("Sinyal dBm değeri kapasite değildir. Hız ve DNS RTT/jitter için Analiz ekranındaki gerçek ölçümleri kullanın.");
        return s.toString();
    }
    String summary() {
        String cpuText=Double.isNaN(cpu)?"Örnek bekleniyor":String.format(Locale.ROOT,"%.1f%% (1 çekirdek = %%100)",cpu);
        String health=batteryHealth==BatteryManager.BATTERY_HEALTH_GOOD?"Android: iyi":batteryHealth==BatteryManager.BATTERY_HEALTH_OVERHEAT?"Android: aşırı sıcak":batteryHealth==BatteryManager.BATTERY_HEALTH_DEAD?"Android: arızalı":batteryHealth==BatteryManager.BATTERY_HEALTH_UNKNOWN?"Verilmedi":"Android durum kodu "+batteryHealth;
        return "TetherMax CPU · "+cpuText+"\nUygulama RAM (PSS) · "+(pssKb<0?"Verilmedi":String.format(Locale.ROOT,"%.1f MiB",pssKb/1024.0))+"\nPil · "+(battery<0?"Verilmedi":"%"+battery)+" · "+(Float.isNaN(batteryC)?"Sıcaklık verilmedi":String.format(Locale.ROOT,"%.1f °C",batteryC))+"\nŞarj · "+(charging?"Şarj oluyor / dolu":"Şarj olmuyor")+(usbPower?" · USB güç kaynağı":"")+"\nPil sağlığı · "+health+" (kapasite yüzdesi verilmez)\nTermal · "+thermalLabel()+"\n"+radio+"\n"+signal+signalAge()+"\nUSB kanal sağlığı · "+(connected?"Kimliği doğrulanmış Windows heartbeat güncel":"Heartbeat bekleniyor / USB yolu doğrulanmadı")+"\nAkış hataları · "+service.flowFailures()+" (tek akış; servis çökmesi değildir)\n"+UsbPairing.listenerHealth+"\n"+service.usbRecovery+"\nOturum · "+connectionMillis()/1000+" sn · Yeniden bağlantı · "+reconnects+"\n"+(interactive?"Ekran açık":"Akıllı boşta · ekran kapalı");
    }
    @Override public synchronized void close() {
        closed=true;unregisterSignal();
        if(receiverRegistered){try{service.unregisterReceiver(receiver);}catch(RuntimeException ignored){}receiverRegistered=false;}
        if(Build.VERSION.SDK_INT>=29&&thermalRegistration!=null)try{thermalRegistration.close();}catch(RuntimeException ignored){}
        thermalRegistration=null;
        try{service.getSystemService(NotificationManager.class).cancel(2);}catch(RuntimeException ignored){}
    }
}
