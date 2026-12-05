package io.tethermax.engine;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;

/** Passive observations of the relay's existing authenticated path probes.
 * No sockets, additional probes, carrier identifiers or inferred radio rates. */
public final class PathHealth {
    private static final long FRESH=TimeUnit.SECONDS.toNanos(2), WINDOW=TimeUnit.SECONDS.toNanos(120);
    private static final class Observation {
        final long at,rtt;
        Observation(long at,long rtt){this.at=at;this.rtt=rtt;}
    }
    private static final class Reflector {
        final ArrayDeque<Observation> history=new ArrayDeque<>();
        long at,rtt;
        boolean present,observed;
    }
    public static final class Snapshot {
        public final boolean valid;
        public final double delayMs;
        public final long sequence;
        Snapshot(boolean valid,double delayMs,long sequence){this.valid=valid;this.delayMs=delayMs;this.sequence=sequence;}
    }
    private final Reflector[] paths={new Reflector(),new Reflector()};
    private long generation,sequence;
    public synchronized long epoch(){return generation;}
    public synchronized void clear(){
        generation++;sequence++;
        for(Reflector path:paths){path.history.clear();path.present=false;path.observed=false;path.at=0;}
    }
    private static int index(String host){return "1.1.1.1".equals(host)?0:"8.8.8.8".equals(host)?1:-1;}
    /** Results from a socket opened on an older Network are rejected. */
    public synchronized void observe(long epoch,String host,long now,long rttNanos,boolean success){
        int i=index(host);if(epoch!=generation||i<0)return;
        Reflector path=paths[i];
        if(path.observed&&now<path.at)return;
        sequence++;
        path.observed=true;path.at=now;
        path.present=success&&rttNanos>0&&rttNanos<=TimeUnit.SECONDS.toNanos(1);
        if(!path.present)return;
        path.rtt=rttNanos;
        while(!path.history.isEmpty()&&now-path.history.peekFirst().at>WINDOW)path.history.removeFirst();
        path.history.addLast(new Observation(now,rttNanos));
        while(path.history.size()>480)path.history.removeFirst();
    }
    public synchronized Snapshot snapshot(long now){
        double excess=Double.POSITIVE_INFINITY;
        for(Reflector path:paths){
            while(!path.history.isEmpty()&&now-path.history.peekFirst().at>WINDOW)path.history.removeFirst();
            if(!path.present||now<path.at||now-path.at>FRESH||path.history.size()<5)return new Snapshot(false,0,sequence);
            long[] samples=new long[path.history.size()];int i=0;
            for(Observation observation:path.history)samples[i++]=observation.rtt;
            Arrays.sort(samples);long baseline=samples[(samples.length-1)/10];
            excess=Math.min(excess,Math.max(0,path.rtt-baseline)/1e6);
        }
        return new Snapshot(true,excess,sequence);
    }
}
