package io.tethermax.engine;

import java.util.concurrent.TimeUnit;

/** Deterministic socket-boundary accounting; no sockets or physical device. */
public final class UploadHealthTest {
    private static void check(boolean value,String message){if(!value)throw new AssertionError(message);}
    private static long ms(long value){return TimeUnit.MILLISECONDS.toNanos(value);}
    public static void main(String[] args)throws Exception {
        UploadHealth health=new UploadHealth();
        UploadHealth.Transfer first=health.open(),second=health.open();
        health.queued(first,16384);health.queued(second,4096);
        health.writing(first,ms(1000),4096);
        UploadHealth.Snapshot snapshot=health.snapshot(ms(1150));
        check(snapshot.pendingBytes==20480&&snapshot.socketPendingBytes==4096,"separate Java queue and socket write");
        check(snapshot.activeWrites==1&&snapshot.oldestWriteMs==150,"in-flight wait visible before completion");
        check(snapshot.acceptedBytes==0&&snapshot.socketMbps==0,"blocked bytes are not accepted throughput");
        health.written(first,ms(1200),true);
        snapshot=health.snapshot(ms(1200));
        check(snapshot.pendingBytes==16384&&snapshot.socketPendingBytes==0,"partial batch completion");
        check(snapshot.recentAcceptedBytes==4096&&snapshot.acceptedBytes==4096,"completed socket acceptance counted");
        check(Math.abs(snapshot.socketMbps-.008192)<.000001&&snapshot.writeP95Ms==200,"rate denominator and wait units");
        health.writing(first,ms(1250),4096);health.written(first,ms(1300),false);
        snapshot=health.snapshot(ms(1300));
        check(snapshot.pendingBytes==16384&&snapshot.acceptedBytes==4096,"failed write not counted as delivered");
        health.close(first);health.close(first);health.close(second);
        check(health.snapshot(ms(1300)).pendingBytes==0,"failure/cancellation cleanup is idempotent");
        snapshot=health.snapshot(ms(5350));
        check(snapshot.recentAcceptedBytes==0&&snapshot.socketMbps==0&&snapshot.writeP95Ms==0,"stale window drains independently of new traffic");
        check(snapshot.acceptedBytes==4096,"cumulative counter survives idle window");

        health=new UploadHealth();first=health.open();health.queued(first,8192);
        health.writing(first,ms(1000),4096);health.clearWindow();
        snapshot=health.snapshot(ms(1200));
        check(snapshot.pendingBytes==0&&snapshot.activeWrites==0,"old Network's blocked write excluded");
        health.written(first,ms(1250),true);
        health.writing(first,ms(1300),4096);health.written(first,ms(1400),true);
        health.queued(first,4096);health.writing(first,ms(1500),4096);health.written(first,ms(1600),true);
        snapshot=health.snapshot(ms(1600));
        check(snapshot.recentAcceptedBytes==0&&snapshot.writeP95Ms==0&&snapshot.pendingBytes==0,"old socket cannot repopulate new pressure or rate");
        check(snapshot.acceptedBytes==12288,"lifetime accepted counter remains monotonic across Network epochs");
        second=health.open();health.queued(second,1024);health.writing(second,ms(1700),1024);
        check(health.snapshot(ms(1800)).socketPendingBytes==1024,"new Network tracks only new sockets");
        health.written(second,ms(1800),true);health.close(second);health.close(first);
        check(health.snapshot(ms(1800)).recentAcceptedBytes==1024&&health.snapshot(ms(1800)).pendingBytes==0,"old cleanup cannot subtract new pending count");
        UploadHealth.Transfer delayedDial=health.open(health.epoch()-1);
        health.queued(delayedDial,2048);health.writing(delayedDial,ms(1900),2048);
        check(health.snapshot(ms(2000)).pendingBytes==0&&health.snapshot(ms(2000)).activeWrites==0,"old dial returning after reset keeps its captured epoch");
        health.written(delayedDial,ms(2000),true);health.close(delayedDial);
        check(health.snapshot(ms(2000)).recentAcceptedBytes==1024,"late old dial cannot add current throughput");

        // nanoTime has an arbitrary signed origin; rate buckets handle negatives.
        health=new UploadHealth();first=health.open();health.queued(first,1024);
        health.writing(first,ms(-1000),1024);health.written(first,ms(-900),true);health.close(first);
        check(health.snapshot(ms(-800)).recentAcceptedBytes==1024,"negative monotonic origin supported");
        check(health.snapshot(ms(-1100)).recentAcceptedBytes==0,"future samples excluded");

        final UploadHealth concurrent=new UploadHealth();
        Thread[] workers=new Thread[4];
        for(int i=0;i<workers.length;i++){
            workers[i]=new Thread(()->{UploadHealth.Transfer transfer=concurrent.open();try{
                for(int n=0;n<1000;n++){concurrent.queued(transfer,4096);concurrent.writing(transfer,ms(1000+n),4096);concurrent.written(transfer,ms(1001+n),true);}
            }finally{concurrent.close(transfer);}});workers[i].start();
        }
        for(Thread worker:workers)worker.join();
        snapshot=concurrent.snapshot(ms(2001));
        check(snapshot.pendingBytes==0&&snapshot.activeWrites==0,"concurrent cleanup");
        check(snapshot.acceptedBytes==4L*1000*4096,"concurrent accounting exact");
        System.out.println("PASS upload health: exact pending socket boundary, blocked-write visibility, failure cleanup, rolling rate and concurrent counters");
    }
}
