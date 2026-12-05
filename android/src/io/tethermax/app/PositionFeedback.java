package io.tethermax.app;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Bounded, identity-free guidance. TCP handshakes are not throughput or game ping. */
public final class PositionFeedback {
    public static final long MAX_MILLIS=180000, ROUND_MILLIS=3000, RADIO_FRESH_MILLIS=15000;
    public static final int MAX_CONNECTIONS=120;
    private static final long WINDOW=15000, PATH_FRESH=6000;
    public static final class Signal {
        public final int grade;
        public final boolean fresh, measuredTime;
        public final long ageMillis;
        private Signal(int grade,boolean fresh,boolean measuredTime,long age){this.grade=grade;this.fresh=fresh;this.measuredTime=measuredTime;ageMillis=age;}
    }
    public static Signal signal(long now,int level,long measuredAt,long eventAt) {
        if(level<0||level>4||eventAt<=0)return new Signal(0,false,false,-1);
        long reference=measuredAt>0?measuredAt:eventAt;
        if(reference>now||reference<0)return new Signal(0,false,measuredAt>0,-1);
        long age=now-reference;
        return new Signal(level<=1?1:level,age<=RADIO_FRESH_MILLIS,measuredAt>0,age);
    }
    public static String label(int grade){return grade==4?"Mükemmel":grade==3?"İyi":grade==2?"Orta":grade==1?"Kötü":"Ölçüm bekleniyor";}
    private static final class Sample {
        final long at;final double rtt;
        Sample(long at,double rtt){this.at=at;this.rtt=rtt;}
    }
    public static final class Window {
        public final boolean ready,fresh,stable;
        public final int grade,attempts,failed;
        public final double medianMs,p95Ms,jitterMs,excessMs;
        private final double firstP95,secondP95;
        private final long at;
        private Window(boolean ready,boolean fresh,boolean stable,int grade,int attempts,int failed,double median,double p95,double jitter,double excess,double first,double second,long at){
            this.ready=ready;this.fresh=fresh;this.stable=stable;this.grade=grade;this.attempts=attempts;this.failed=failed;
            medianMs=median;p95Ms=p95;jitterMs=jitter;excessMs=excess;firstP95=first;secondP95=second;this.at=at;
        }
    }
    public static final class Best {
        public final long elapsedMillis;
        public final int grade,signalGrade;
        public final boolean signalFresh;
        public final double p95Ms,jitterMs;
        private final Window window;
        private Best(Window window,long started,Signal signal){
            this.window=window;elapsedMillis=window.at-started;signalFresh=signal.fresh;signalGrade=signal.fresh?signal.grade:0;
            grade=signal.fresh?Math.min(window.grade,signal.grade):Math.min(3,window.grade);p95Ms=window.p95Ms;jitterMs=window.jitterMs;
        }
    }
    public static final class Snapshot {
        public final Window current;
        public final Best best;
        public final boolean running;
        public final int connections;
        public final long remainingMillis;
        private Snapshot(Window current,Best best,boolean running,int connections,long remaining){this.current=current;this.best=best;this.running=running;this.connections=connections;remainingMillis=remaining;}
    }
    private final List<ArrayDeque<Sample>> paths=new ArrayList<>();
    private final double[] baseline={Double.NaN,Double.NaN};
    private final long started;
    private boolean running=true;
    private int connections;
    private long evidence,rankedEvidence=-1;
    private long radioStableSince=-1,radioObservedAt=-1;
    private int radioGrade=-1;
    private Best best;
    public PositionFeedback(long started){if(started<0)throw new IllegalArgumentException("negative start");this.started=started;paths.add(new ArrayDeque<Sample>());paths.add(new ArrayDeque<Sample>());}
    public synchronized void stop(){running=false;}
    /** Each real connection contributes once. Repainted UI and late workers cannot add evidence. */
    public synchronized void observe(long now,int endpoint,double rttMs){
        if(!running||endpoint<0||endpoint>1||now<started||now-started>=MAX_MILLIS||connections>=MAX_CONNECTIONS)return;
        ArrayDeque<Sample> path=paths.get(endpoint);
        if(!path.isEmpty()&&now<=path.peekLast().at)return;
        double value=Double.isFinite(rttMs)&&rttMs>0&&rttMs<=2000?rttMs:-1;
        path.addLast(new Sample(now,value));while(path.size()>16)path.removeFirst();connections++;evidence++;
        if(value>0&&(Double.isNaN(baseline[endpoint])||value<baseline[endpoint]))baseline[endpoint]=value;
    }
    public synchronized Snapshot snapshot(long now,Signal signal){
        if(now<started||now-started>=MAX_MILLIS)running=false;
        // Live signal reacts immediately, but a newly improved radio callback
        // cannot rank a new place using a TCP window measured at the old place.
        if(!signal.fresh){radioStableSince=-1;radioGrade=-1;}
        else if(radioStableSince<0||signal.grade!=radioGrade||now<radioObservedAt||now-radioObservedAt>4000){radioStableSince=now;radioGrade=signal.grade;}
        radioObservedAt=now;
        boolean radioStable=signal.fresh&&radioStableSince>=0&&now-radioStableSince>=9000;
        Window window=window(now,signal);
        if(running&&window.stable&&evidence!=rankedEvidence&&(!signal.fresh||radioStable)){
            rankedEvidence=evidence;Best candidate=new Best(window,started,signal);
            double candidateCost=cost(window),bestCost=best==null?Double.POSITIVE_INFINITY:cost(best.window);
            if(best==null||candidate.grade>best.grade||(candidate.grade==best.grade&&(candidateCost<bestCost-5||(Math.abs(candidateCost-bestCost)<=5&&candidate.signalGrade>best.signalGrade))))best=candidate;
        }
        return new Snapshot(window,best,running,connections,Math.max(0,MAX_MILLIS-Math.max(0,now-started)));
    }
    private double cost(Window window){return Math.max(Math.max(0,window.firstP95-baseline[0]),Math.max(0,window.secondP95-baseline[1]))+window.jitterMs*1.5;}
    private Window window(long now,Signal signal){
        int attempts=0,failed=0;boolean enough=true,fresh=true;
        double median=0,p95=0,jitter=0,excess=0;double[] p95s={Double.NaN,Double.NaN};
        long oldest=Long.MAX_VALUE,newest=0;
        for(int endpoint=0;endpoint<2;endpoint++){
            ArrayDeque<Sample> path=paths.get(endpoint);
            while(!path.isEmpty()&&now-path.peekFirst().at>WINDOW)path.removeFirst();
            enough&=path.size()>=4;
            fresh&=!path.isEmpty()&&now>=path.peekLast().at&&now-path.peekLast().at<=PATH_FRESH;
            List<Double> values=new ArrayList<>();double previous=-1,variation=0;int pairs=0;
            for(Sample sample:path){attempts++;oldest=Math.min(oldest,sample.at);newest=Math.max(newest,sample.at);if(sample.rtt<0){failed++;previous=-1;continue;}values.add(sample.rtt);if(previous>0){variation+=Math.abs(previous-sample.rtt);pairs++;}previous=sample.rtt;}
            if(values.size()<3){enough&=path.size()>=4;p95s[endpoint]=Double.NaN;continue;}
            Collections.sort(values);double endpointP95=values.get((int)Math.ceil(values.size()*.95)-1);
            p95s[endpoint]=endpointP95;median+=values.get((values.size()-1)/2)/2.0;p95=Math.max(p95,endpointP95);
            jitter=Math.max(jitter,pairs==0?0:variation/pairs);
            excess=Math.max(excess,Math.max(0,endpointP95-baseline[endpoint]));
        }
        boolean valid=Double.isFinite(p95s[0])&&Double.isFinite(p95s[1]);
        double failureRate=attempts==0?1:failed/(double)attempts;
        int grade=!enough||!fresh?0:!valid?1:failureRate==0&&p95<=100&&jitter<=15?4:failureRate<=.10&&p95<=160&&jitter<=35?3:failureRate<=.20&&p95<=300&&jitter<=100?2:1;
        if(!signal.fresh)grade=Math.min(3,grade);
        boolean stable=enough&&fresh&&valid&&failed==0&&jitter<=25&&oldest!=Long.MAX_VALUE&&newest-oldest>=9000&&now-started>=12000;
        return new Window(enough,fresh,stable,grade,attempts,failed,valid?median:Double.NaN,valid?p95:Double.NaN,valid?jitter:Double.NaN,valid?excess:Double.NaN,p95s[0],p95s[1],newest);
    }
}
