package io.tethermax.engine;

import java.io.InterruptedIOException;
import java.util.concurrent.TimeUnit;

/** Short authenticated session lease; bulk TCP backpressure before cellular send.
 * Small writes and UDP never queue behind this limiter. No radio/QoS guarantee. */
public final class GamingAssist {
    private static final long LEASE=TimeUnit.SECONDS.toNanos(8);
    private static final int BURST=4096;
    private boolean enabled=true, selected;
    private long heartbeat, refill, waitedNanos, waits, adaptiveUntil;
    private double ceiling, adaptiveCeiling, tokens=BURST;
    public synchronized void setEnabled(boolean value){enabled=value;notifyAll();}
    public synchronized boolean enabled(){return enabled;}
    public synchronized void update(long now,boolean gaming,double uploadMbps){
        if(!Double.isFinite(uploadMbps)||uploadMbps<0||uploadMbps>10000)throw new IllegalArgumentException("invalid upload ceiling");
        refill(now);
        if(!fresh(now)||selected!=gaming)tokens=BURST;
        selected=gaming;heartbeat=now;ceiling=uploadMbps;refill=now;notifyAll();
    }
    public synchronized void clear(){selected=false;heartbeat=0;ceiling=0;adaptiveCeiling=0;adaptiveUntil=0;tokens=BURST;notifyAll();}
    /** Absolute shared bulk budget, never a multiplier on the gaming budget.
     * The caller passes its remaining evidence lease, so cached decisions cannot
     * extend the original observation lifetime. Zero clears immediately. */
    public synchronized void updateAdaptive(long now,double uploadMbps,long leaseMillis){
        if(!Double.isFinite(uploadMbps)||uploadMbps<0||uploadMbps>10000||
           (uploadMbps>0&&(leaseMillis<1||leaseMillis>8000)))throw new IllegalArgumentException("invalid adaptive budget/lease");
        refill(now);
        if(adaptiveMbps(now)==0)tokens=BURST;
        adaptiveCeiling=uploadMbps;
        adaptiveUntil=uploadMbps==0?0:now+TimeUnit.MILLISECONDS.toNanos(leaseMillis);
        notifyAll();
    }
    public synchronized void clearAdaptive(){adaptiveCeiling=0;adaptiveUntil=0;notifyAll();}
    public synchronized double adaptiveMbps(long now){return adaptiveUntil!=0&&now<adaptiveUntil?adaptiveCeiling:0;}
    private boolean fresh(long now){return heartbeat!=0&&now>=heartbeat&&now-heartbeat<LEASE;}
    /** Last authenticated host ceiling; zero also means unavailable/unlimited. */
    public synchronized double hostUploadMbps(long now){return fresh(now)?ceiling:0;}
    public synchronized boolean active(long now,boolean manual){return enabled&&(manual||(fresh(now)&&selected));}
    private double rate(long now){
        // Windows already chooses headroom from measured congestion. Mirror its
        // absolute budget without reducing the same learned ceiling a second time.
        double game=enabled&&selected&&fresh(now)&&ceiling>0?ceiling:0;
        double adaptive=adaptiveMbps(now);
        double budget=game==0?adaptive:adaptive==0?game:Math.min(game,adaptive);
        return budget*1e6/8;
    }
    private void refill(long now){
        if(refill!=0&&now>=refill)tokens=Math.min(BURST,tokens+(now-refill)/1e9*rate(now));
        refill=now;
    }
    // Pure step for deterministic tests. Never reserves future time: changing or
    // expiring a lease releases all waiters without lingering scheduling debt.
    synchronized long delay(long now,int size){
        if(size<0||size>BURST)throw new IllegalArgumentException("invalid TCP chunk");
        refill(now);double bytesPerSecond=rate(now);
        if(size<=1200||bytesPerSecond==0)return 0;
        if(tokens>=size){tokens-=size;return 0;}
        return Math.max(1,(long)Math.ceil((size-tokens)*1e9/bytesPerSecond));
    }
    public synchronized void await(int size)throws InterruptedIOException {
        long start=System.nanoTime();boolean waited=false;
        for(;;){
            long delay=delay(System.nanoTime(),size);
            if(delay==0){if(waited){waits++;waitedNanos+=System.nanoTime()-start;}return;}
            waited=true;
            try{TimeUnit.NANOSECONDS.timedWait(this,Math.min(delay,TimeUnit.MILLISECONDS.toNanos(20)));}
            catch(InterruptedException canceled){Thread.currentThread().interrupt();throw new InterruptedIOException("bulk pacing interrupted");}
        }
    }
    public synchronized double bulkMbps(long now){return rate(now)*8/1e6;}
    public synchronized long waits(){return waits;}
    public synchronized long waitedMicros(){return waitedNanos/1000;}
}
