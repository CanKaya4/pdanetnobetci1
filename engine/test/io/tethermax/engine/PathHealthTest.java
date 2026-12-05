package io.tethermax.engine;

import java.util.concurrent.TimeUnit;

/** Deterministic passive-measurement checks. No network or physical device. */
public final class PathHealthTest {
    private static int assertions;
    private static void check(boolean condition){if(!condition)throw new AssertionError("path assertion "+assertions);assertions++;}
    private static long ms(long value){return TimeUnit.MILLISECONDS.toNanos(value);}
    public static void main(String[] args){
        PathHealth p=new PathHealth();long t=ms(1000),epoch=p.epoch();
        check(!p.snapshot(t).valid);
        for(int i=0;i<4;i++){
            p.observe(epoch,"1.1.1.1",t+i*ms(100),ms(20),true);
            p.observe(epoch,"8.8.8.8",t+i*ms(100),ms(60),true);
        }
        check(!p.snapshot(t+ms(300)).valid);
        p.observe(epoch,"1.1.1.1",t+ms(400),ms(20),true);
        p.observe(epoch,"8.8.8.8",t+ms(400),ms(60),true);
        check(p.snapshot(t+ms(400)).valid&&p.snapshot(t+ms(400)).delayMs==0);
        long before=p.snapshot(t+ms(400)).sequence;
        p.observe(epoch,"1.1.1.1",t+ms(500),ms(120),true);
        check(p.snapshot(t+ms(500)).delayMs==0); // One slow service is not congestion.
        p.observe(epoch,"8.8.8.8",t+ms(500),ms(200),true);
        check(Math.abs(p.snapshot(t+ms(500)).delayMs-100)<.00001);
        check(p.snapshot(t+ms(500)).sequence==before+2);
        p.observe(epoch,"8.8.8.8",t+ms(600),0,false);
        check(!p.snapshot(t+ms(600)).valid&&p.snapshot(t+ms(600)).sequence==before+3);
        p.observe(epoch,"8.8.8.8",t+ms(550),ms(60),true);
        check(!p.snapshot(t+ms(600)).valid&&p.snapshot(t+ms(600)).sequence==before+3); // A reordered success cannot undo a newer failure.
        p.observe(epoch,"8.8.8.8",t+ms(700),ms(60),true);
        check(p.snapshot(t+ms(700)).valid);
        check(!p.snapshot(t+ms(2601)).valid); // One reflector aged beyond 2 seconds.
        long sequence=p.snapshot(t+ms(700)).sequence;
        p.observe(epoch,"malicious.invalid",t+ms(800),ms(1),true);
        check(p.snapshot(t+ms(800)).sequence==sequence);
        p.clear();check(!p.snapshot(t+ms(800)).valid&&p.snapshot(t+ms(800)).sequence>sequence);
        sequence=p.snapshot(t+ms(800)).sequence;
        p.observe(epoch,"1.1.1.1",t+ms(900),ms(1),true);
        check(p.snapshot(t+ms(900)).sequence==sequence); // Old Network cannot repopulate.
        epoch=p.epoch();p.observe(epoch,"1.1.1.1",t+ms(900),ms(1),true);
        check(!p.snapshot(t+ms(900)).valid); // New Network needs warm-up.
        System.out.println("PASS "+assertions+" passive dual-path freshness/baseline/epoch assertions; no network access");
    }
}
