package io.tethermax.app;

import android.net.Network;
import android.os.SystemClock;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** Explicit foreground-only, three-minute handshake measurement. No GPS or scans. */
final class PositionFinder implements AutoCloseable {
    interface Check {String stoppedReason();}
    interface Finished {void finish(String reason);}
    private final Network network;
    private final PositionFeedback feedback;
    private final Check check;
    private final Finished finished;
    private final AtomicBoolean canceled=new AtomicBoolean();
    private final AtomicReference<Socket> active=new AtomicReference<>();
    private final Thread worker;
    private final long started;
    PositionFinder(Network network,PositionFeedback feedback,Check check,Finished finished,long started){
        this.network=network;this.feedback=feedback;this.check=check;this.finished=finished;this.started=started;
        worker=new Thread(this::run,"TetherMax-position-finder");
    }
    void start(){worker.start();}
    private String stopReason(){
        if(canceled.get()||Thread.currentThread().isInterrupted())return "Konum bulma durduruldu.";
        if(SystemClock.elapsedRealtime()-started>=PositionFeedback.MAX_MILLIS)return "3 dakikalık konum bulma tamamlandı.";
        return check.stoppedReason();
    }
    private void run(){
        String reason="3 dakikalık konum bulma tamamlandı.";
        try {
            byte[][] hosts={{1,1,1,1},{8,8,8,8}};
            for(int round=0;round<PositionFeedback.MAX_CONNECTIONS/2;round++){
                long roundStarted=SystemClock.elapsedRealtime();
                for(int endpoint=0;endpoint<2;endpoint++){
                    String stopped=stopReason();if(stopped!=null){reason=stopped;return;}
                    double rtt=-1;Socket socket=network.getSocketFactory().createSocket();
                    active.set(socket);
                    try(Socket owned=socket){
                        stopped=stopReason();if(stopped!=null){reason=stopped;return;}
                        long at=SystemClock.elapsedRealtimeNanos();
                        long remaining=PositionFeedback.MAX_MILLIS-(SystemClock.elapsedRealtime()-started);
                        owned.connect(new InetSocketAddress(InetAddress.getByAddress(hosts[endpoint]),443),(int)Math.max(1,Math.min(1000,remaining)));
                        rtt=(SystemClock.elapsedRealtimeNanos()-at)/1000000.0;
                    }catch(IOException unavailable){/* Failed attempts remain visible in the rolling window. */}
                    finally{active.compareAndSet(socket,null);}
                    stopped=stopReason();if(stopped!=null){reason=stopped;return;}
                    feedback.observe(SystemClock.elapsedRealtime(),endpoint,rtt);
                }
                // Delayed work never catches up by issuing a burst of probes.
                long now=SystemClock.elapsedRealtime();
                long wait=Math.min(roundStarted+PositionFeedback.ROUND_MILLIS-now,started+PositionFeedback.MAX_MILLIS-now);
                if(wait>0)Thread.sleep(wait);
            }
        }catch(InterruptedException stopped){Thread.currentThread().interrupt();reason="Konum bulma durduruldu.";}
        catch(IOException|RuntimeException unavailable){reason="Konum ölçümü açılamadı; hücresel bağlantıyı kontrol edin.";}
        finally{feedback.stop();finished.finish(reason);}
    }
    @Override public void close(){
        canceled.set(true);feedback.stop();Socket socket=active.getAndSet(null);
        if(socket!=null)try{socket.close();}catch(IOException ignored){}
        worker.interrupt();
    }
}
