package io.tethermax.app;

public final class PositionFeedbackTest {
    private static void require(boolean value,String message){if(!value)throw new AssertionError(message);}
    private static void near(double actual,double expected){require(Math.abs(actual-expected)<.000001,actual+" != "+expected);}
    private static PositionFeedback.Signal radio(long now,int level){return PositionFeedback.signal(now,level,now,now);}
    private static void round(PositionFeedback feedback,int index,double first,double second){round(feedback,index,first,second,4);}
    private static void round(PositionFeedback feedback,int index,double first,double second,int level){long at=1000+index*3000L;feedback.observe(at+1,0,first);feedback.observe(at+2,1,second);feedback.snapshot(at+2,radio(at+2,level));}
    private static PositionFeedback prepared(double first,double second){return prepared(first,second,4);}
    private static PositionFeedback prepared(double first,double second,int level){PositionFeedback f=new PositionFeedback(1000);for(int n=0;n<=4;n++)round(f,n,first,second,level);return f;}
    public static void main(String[] args){
        require(!PositionFeedback.signal(20000,4,1000,19999).fresh,"fresh callback repainted stale modem measurement");
        require(!PositionFeedback.signal(1000,4,1100,1000).fresh,"future modem timestamp accepted");
        require(!PositionFeedback.signal(1000,-1,1000,1000).fresh,"missing signal became a grade");
        require(!PositionFeedback.signal(1000,5,1000,1000).fresh,"invalid level accepted");
        require(PositionFeedback.signal(2000,4,0,1000).fresh&&!PositionFeedback.signal(2000,4,0,1000).measuredTime,"event timestamp fallback mislabeled modem age");
        for(int level=0;level<=4;level++)require(PositionFeedback.label(radio(1000,level).grade).length()>0,"missing signal feedback label");

        PositionFeedback f=new PositionFeedback(1000);
        for(int n=0;n<3;n++)round(f,n,30,80);
        PositionFeedback.Snapshot s=f.snapshot(7002,radio(7002,4));
        require(!s.current.ready&&s.best==null,"warmup invented a winner");
        round(f,3,30,80);s=f.snapshot(10002,radio(10002,4));
        require(s.current.ready&&!s.current.stable&&s.best==null,"winner recorded before twelve seconds");
        round(f,4,30,80);s=f.snapshot(13002,radio(13002,4));
        require(s.current.stable&&s.current.grade==4&&s.best!=null&&s.best.grade==4,"stable fresh evidence did not select a position");
        near(s.current.jitterMs,0);near(s.current.excessMs,0);
        PositionFeedback.Best winner=s.best;
        require(f.snapshot(14002,radio(14002,4)).best==winner,"UI refresh rewrote the winning time");

        f=prepared(30,300);s=f.snapshot(13002,radio(13002,4));
        near(s.current.jitterMs,0);near(s.current.excessMs,0);
        require(s.current.stable,"different endpoint baselines were mistaken for jitter");
        f=prepared(30,80,-1);s=f.snapshot(13002,PositionFeedback.signal(13002,-1,0,0));
        require(s.current.grade<=3&&s.best!=null&&!s.best.signalFresh&&s.best.grade<=3,"missing RF produced a perfect verdict");
        s=f.snapshot(20003,radio(20003,4));require(!s.current.fresh&&s.current.grade==0,"old path evidence stayed live");

        f=new PositionFeedback(1000);
        double[] invalid={Double.NaN,Double.POSITIVE_INFINITY,-1,0,2500};
        for(int n=0;n<5;n++)round(f,n,invalid[n],invalid[n]);
        s=f.snapshot(13002,radio(13002,4));
        require(s.current.ready&&s.current.failed==10&&s.current.grade==1&&s.best==null,"invalid/failed samples became a good position");

        f=prepared(40,90);winner=f.snapshot(13002,radio(13002,4)).best;
        for(int n=5;n<12;n++){round(f,n,20,70);f.snapshot(1002+n*3000L,radio(1002+n*3000L,4));}
        s=f.snapshot(34002,radio(34002,4));
        require(s.best!=null&&s.best.elapsedMillis>winner.elapsedMillis&&s.best.p95Ms<winner.p95Ms,"endpoint-normalized improvement was not selected");
        winner=s.best;
        for(int n=12;n<18;n++){round(f,n,n%2==0?40:400,n%2==0?80:600);f.snapshot(1002+n*3000L,radio(1002+n*3000L,4));}
        require(f.snapshot(52002,radio(52002,4)).best==winner,"unstable movement overwrote the stable winner");

        f=prepared(30,80,2);s=f.snapshot(13002,radio(13002,2));require(s.best.grade==2,"weak RF ignored in overall best-place grade");
        round(f,5,30,80);s=f.snapshot(16002,radio(16002,4));require(s.best.grade==2,"single improved RF callback ranked old-position TCP evidence");
        for(int n=6;n<=8;n++)round(f,n,30,80);
        s=f.snapshot(25002,radio(25002,4));require(s.best.grade==4,"sustained stronger RF in stable path window was not recognized");
        winner=s.best;int connections=s.connections;f.stop();round(f,6,1,1);s=f.snapshot(19002,radio(19002,4));
        require(!s.running&&s.connections==connections&&s.best==winner,"late canceled worker changed evidence or winner");

        f=prepared(30,80);f.snapshot(13002,radio(13002,4));
        s=f.snapshot(181000,radio(181000,4));require(!s.running&&s.remainingMillis==0,"three-minute deadline did not stop authority");
        int stoppedCount=s.connections;round(f,61,1,1);require(f.snapshot(184002,radio(184002,4)).connections==stoppedCount,"post-deadline worker added evidence");
        f=new PositionFeedback(1000);for(int n=0;n<100;n++){f.observe(1001+n*10L,0,20);f.observe(1002+n*10L,1,40);}
        require(f.snapshot(2000,radio(2000,4)).connections==120,"connection budget exceeded");
        System.out.println("PASS position finder: live rolling feedback, modem freshness, missing/invalid evidence, separate endpoint baselines, stable best memory, cancellation and three-minute/120-connection bounds");
    }
}
