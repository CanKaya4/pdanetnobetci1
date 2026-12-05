package io.tethermax.engine;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicBoolean;

/** Versioned, authenticated TCP/UDP flow relay. No route, DNS or adapter configuration. */
public final class Relay implements AutoCloseable {
    public static final int MAX_DATAGRAM = 65507;
    private static final int MAX_FLOWS = 256;
    public interface Endpoint extends Closeable {
        InputStream input() throws IOException;
        OutputStream output() throws IOException;
        void shutdownOutput() throws IOException;
        void setReadTimeout(int millis) throws IOException;
    }
    /** Android implementation MUST resolve and open sockets on the selected cellular Network. */
    public interface Dialer {
        Socket tcp(String host, int port) throws IOException;
        DatagramFlow udp(String host, int port) throws IOException;
        default String networkInfo() { return "fixture"; }
        default void onMode(String mode) { }
        default void onDnsProfile(String profile) { }
        default void onHostTelemetry(String telemetry) throws IOException { }
        default boolean encryptedDns(){return false;}
        default byte[] dns(String profile,byte[] query)throws IOException{throw new IOException("Encrypted DNS unavailable");}
    }
    /** Unconnected socket preserves zero-length datagrams on desktop Java as well as Android.
     * Incoming peer validation is performed by the relay before forwarding each reply. */
    public static final class DatagramFlow implements Closeable {
        public final DatagramSocket socket;
        public final InetSocketAddress peer;
        public DatagramFlow(DatagramSocket socket, InetSocketAddress peer) {
            this.socket = socket; this.peer = peer;
        }
        @Override public void close() { socket.close(); }
    }
    private final Dialer dialer;
    private final long halfClosedIdleMillis;
    private final AtomicLong expiredHalfClosed=new AtomicLong(),rejectedDataFlows=new AtomicLong();
    private final byte[] token;
    private final Semaphore slots = new Semaphore(MAX_FLOWS+8);
    private final Semaphore dataSlots = new Semaphore(MAX_FLOWS);
    private final Semaphore controlSlots = new Semaphore(4);
    private final Semaphore probeSlots = new Semaphore(2);
    private final Set<Closeable> live = ConcurrentHashMap.newKeySet();
    private final ExecutorService workers = new ThreadPoolExecutor(0,MAX_FLOWS*2+24,30,TimeUnit.SECONDS,
        new SynchronousQueue<Runnable>(),r->{Thread t=new Thread(r,"TetherMax-relay");t.setDaemon(true);return t;});
    public final AtomicLong flowFailures=new AtomicLong(),runtimeFailures=new AtomicLong();
    public volatile String lastFailureKind="none";
    private void flowFailed(Throwable error){if(stopped||error instanceof EOFException)return;flowFailures.incrementAndGet();if(error instanceof RuntimeException)runtimeFailures.incrementAndGet();lastFailureKind=error.getClass().getSimpleName();}
    private volatile boolean stopped;
    public final AtomicLong uploaded = new AtomicLong();
    public final AtomicLong downloaded = new AtomicLong();
    private volatile String requestedMode = "auto";
    private final GamingAssist gaming=new GamingAssist();
    private final PathHealth pathHealth=new PathHealth();
    private final UploadHealth uploadHealth=new UploadHealth();
    private final Set<Closeable> probeLive=ConcurrentHashMap.newKeySet();
    public void setGamingAssist(boolean enabled){gaming.setEnabled(enabled);}
    public void updateGamingSession(boolean active,double uploadMbps){gaming.update(System.nanoTime(),active,uploadMbps);}
    public synchronized void clearGamingSession(){
        gaming.clear();gaming.clearAdaptive();pathHealth.clear();uploadHealth.clearWindow();
        for(Closeable flow:probeLive)closeQuietly(flow);probeLive.clear();
    }
    public PathHealth.Snapshot pathHealth(){return pathHealth.snapshot(System.nanoTime());}
    public UploadHealth.Snapshot uploadHealth(){return uploadHealth.snapshot(System.nanoTime());}
    public void updateAdaptiveUpload(double uploadMbps){updateAdaptiveUpload(uploadMbps,8000);}
    public synchronized void updateAdaptiveUpload(double uploadMbps,long leaseMillis){
        gaming.updateAdaptive(System.nanoTime(),!stopped&&"auto".equals(requestedMode)?uploadMbps:0,leaseMillis);
    }
    public double adaptiveUploadMbps(){return gaming.adaptiveMbps(System.nanoTime());}
    private boolean bulkPacingActive(){return gaming.bulkMbps(System.nanoTime())>0;}
    public boolean gamingActive(){return gaming.active(System.nanoTime(),"gaming".equals(requestedMode));}
    public String gamingStatus(){if(!gaming.enabled())return "Android oyun desteği · kapalı";return "Android oyun desteği · "+(gamingActive()?"etkin":"bekliyor")+" · büyük TCP yükleme tavanı "+String.format(Locale.ROOT,"%.3f",gaming.bulkMbps(System.nanoTime()))+" Mbps (0: tavan yok) · bekletilen yazma "+gaming.waits()+" · toplam bekleme "+gaming.waitedMicros()+" µs";}
    private volatile String dnsProfile = "system";
    private volatile String dnsError;
    public String dnsError(){return dnsError;}
    private final Set<Closeable> dnsLive = ConcurrentHashMap.newKeySet();
    public String dnsProfile() { return dnsProfile; }
    public static boolean validDnsProfile(String profile) { return Arrays.asList("system","adguard","family","cloudflare").contains(profile); }
    public static String dnsTarget(String profile,String original) {
        if("adguard".equals(profile))return "94.140.14.14";
        if("family".equals(profile))return "94.140.14.15";
        if("cloudflare".equals(profile))return "1.1.1.1";
        return original;
    }
    public synchronized boolean setDnsProfile(String profile) {
        if(!validDnsProfile(profile))return false;
        if(!profile.equals(dnsProfile)){dnsProfile=profile;dnsError=null;modeRevision.incrementAndGet();dialer.onDnsProfile(profile);for(Closeable flow:dnsLive)closeQuietly(flow);dnsLive.clear();}
        return true;
    }
    private final AtomicLong modeRevision = new AtomicLong(1);
    public volatile String hostTelemetry;
    public volatile long hostTelemetryNanos;
    public String requestedMode() { return requestedMode; }
    public static boolean validMode(String mode) { return Arrays.asList("auto","gaming","streaming","daily","maximum").contains(mode); }
    public synchronized boolean setMode(String mode) {
        if (!validMode(mode)) return false;
        if(!"auto".equals(mode))gaming.clearAdaptive();
        if (!mode.equals(requestedMode)) { requestedMode=mode;modeRevision.incrementAndGet();dialer.onMode(mode); }
        return true;
    }
    private static String quote(String value) {
        StringBuilder result=new StringBuilder("\"");
        for (char c:value.toCharArray()) { if(c=='"'||c=='\\')result.append('\\').append(c);else if(c<32)result.append(String.format(Locale.ROOT,"\\u%04x",(int)c));else result.append(c); }
        return result.append('"').toString();
    }
    public synchronized String controlStatus() {
        long age=hostTelemetryNanos==0?-1:TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-hostTelemetryNanos);
        PathHealth.Snapshot path=pathHealth();
        UploadHealth.Snapshot upload=uploadHealth();
        String identity=dialer.networkInfo();
        return "{\"mode\":"+quote(requestedMode)+",\"dnsProfile\":"+quote(dnsProfile)+",\"revision\":"+modeRevision.get()+",\"uploaded\":"+uploaded.get()+",\"downloaded\":"+downloaded.get()+",\"networkIdentity\":"+quote(identity)+",\"network\":"+quote(identity+(dnsError==null?"":" · DNS-over-HTTPS hatası: "+dnsError))+",\"hostAgeMs\":"+age+",\"activeDataFlows\":"+(MAX_FLOWS-dataSlots.availablePermits())+",\"rejectedDataFlows\":"+rejectedDataFlows.get()+",\"expiredHalfClosed\":"+expiredHalfClosed.get()+",\"adaptiveBulkUploadMbps\":"+adaptiveUploadMbps()+",\"phonePathValid\":"+path.valid+",\"phonePathDelayMs\":"+path.delayMs+",\"phonePathSequence\":"+path.sequence+
            ",\"hostUploadCeilingMbps\":"+gaming.hostUploadMbps(System.nanoTime())+",\"phoneUploadMetric\":\"tcp-socket-acceptance\",\"phoneUploadPendingBytes\":"+upload.pendingBytes+
            ",\"phoneUploadSocketPendingBytes\":"+upload.socketPendingBytes+",\"phoneUploadActiveWrites\":"+upload.activeWrites+
            ",\"phoneUploadBlockedMs\":"+upload.oldestWriteMs+",\"phoneUploadSocketMbps\":"+upload.socketMbps+
            ",\"phoneUploadRecentBytes\":"+upload.recentAcceptedBytes+",\"phoneUploadWindowMs\":"+UploadHealth.WINDOW_MS+
            ",\"phoneUploadP95WriteMs\":"+upload.writeP95Ms+",\"phoneUploadAcceptedBytes\":"+upload.acceptedBytes+"}";
    }
    private void control(Endpoint endpoint,DataInputStream in,DataOutputStream out) throws IOException {
        endpoint.setReadTimeout(15000);out.writeByte(0);out.flush();
        while(!stopped) {
            int command=in.readUnsignedByte();
            if(command==1) { byte[] status=controlStatus().getBytes(StandardCharsets.UTF_8);out.writeInt(status.length);out.write(status);out.flush(); }
            else if(command==2) {
                int size=in.readUnsignedByte();if(size<1||size>16)throw new IOException("invalid mode length");
                byte[] bytes=new byte[size];in.readFully(bytes);out.writeByte(setMode(new String(bytes,StandardCharsets.US_ASCII))?0:2);out.flush();
            } else if(command==4) {
                int size=in.readUnsignedByte();if(size<1||size>16)throw new IOException("invalid DNS profile length");
                byte[] bytes=new byte[size];in.readFully(bytes);out.writeByte(setDnsProfile(new String(bytes,StandardCharsets.US_ASCII))?0:2);out.flush();
            } else if(command==3) {
                int size=in.readUnsignedShort();if(size<2||size>4096)throw new IOException("invalid telemetry length");
                byte[] bytes=new byte[size];in.readFully(bytes);
                if(bytes[0]!='{'||bytes[size-1]!='}')throw new IOException("invalid telemetry framing");
                String telemetry=new String(bytes,StandardCharsets.UTF_8);dialer.onHostTelemetry(telemetry);
                hostTelemetry=telemetry;hostTelemetryNanos=System.nanoTime();out.writeByte(0);out.flush();
            } else throw new IOException("unknown control command");
        }
    }

    public Relay(Dialer dialer, String token) {
        this(dialer,token,30000);
    }
    Relay(Dialer dialer,String token,long halfClosedIdleMillis) {
        if (!token.matches("[a-f0-9]{32}")) throw new IllegalArgumentException("32 hex character pairing code required");
        if(halfClosedIdleMillis<1||halfClosedIdleMillis>300000)throw new IllegalArgumentException("Invalid half-closed idle timeout");
        this.dialer = dialer;
        this.halfClosedIdleMillis=halfClosedIdleMillis;
        this.token = token.getBytes(StandardCharsets.US_ASCII);
    }
    public synchronized void accept(Endpoint endpoint) throws IOException {
        if (stopped || !slots.tryAcquire()) { endpoint.close(); return; }
        live.add(endpoint);
        try {workers.execute(() -> {
            try { handle(endpoint); } catch (IOException | RuntimeException error) {
                flowFailed(error);
                // Per-flow failures close that flow; no global network mutation or retry loop.
            } finally { live.remove(endpoint); closeQuietly(endpoint); slots.release(); }
        });}catch(RejectedExecutionException error){live.remove(endpoint);slots.release();closeQuietly(endpoint);flowFailed(error);}
    }
    private void handle(Endpoint endpoint) throws IOException {
        DataInputStream in = new DataInputStream(endpoint.input());
        DataOutputStream out = new DataOutputStream(endpoint.output());
        byte[] magic = new byte[4]; in.readFully(magic);
        if (!Arrays.equals(magic, new byte[]{'T','M','A','X'}) || in.readUnsignedByte() != 1) return;
        byte[] received = new byte[32]; in.readFully(received);
        if (!MessageDigest.isEqual(token, received)) { out.writeByte(2); out.flush(); return; }
        int mode = in.readUnsignedByte();
        int length = in.readUnsignedShort();
        if (length < 1 || length > 253 || (mode != 1 && mode != 2 && mode!=3 && mode!=4)) { out.writeByte(3); out.flush(); return; }
        byte[] hostname = new byte[length]; in.readFully(hostname);
        String host = new String(hostname, StandardCharsets.US_ASCII);
        if (!host.matches("[A-Za-z0-9.:%_-]+")) { out.writeByte(3); out.flush(); return; }
        int port = in.readUnsignedShort();
        if (port == 0) { out.writeByte(3); out.flush(); return; }
        if(mode==3) { if(!host.equals("control")||port!=1){out.writeByte(3);out.flush();return;}if(!controlSlots.tryAcquire()){out.writeByte(1);out.flush();return;}try{control(endpoint,in,out);}finally{controlSlots.release();}return; }
        if(mode==4) {
            if(port!=53||(!host.equals("1.1.1.1")&&!host.equals("8.8.8.8"))){out.writeByte(3);out.flush();return;}
            if(!probeSlots.tryAcquire()){out.writeByte(1);out.flush();return;}
            try{pathProbe(endpoint,in,out,host);}finally{probeSlots.release();}
            return;
        }
        if(!dataSlots.tryAcquire()){rejectedDataFlows.incrementAndGet();out.writeByte(1);out.flush();return;}
        try {
        boolean dns=port==53;String dnsAtOpen=dnsProfile;
        if(dns&&!"system".equals(dnsAtOpen)&&dialer.encryptedDns()){
            dnsLive.add(endpoint);try{endpoint.setReadTimeout(60000);out.writeByte(0);out.flush();while(!stopped){int size=in.readUnsignedShort();if(size<12)throw new IOException("DNS frame too short");byte[] query=new byte[size];in.readFully(query);byte[] response;try{response=dialer.dns(dnsAtOpen,query);dnsError=null;}catch(IOException e){dnsError=e.getClass().getSimpleName();throw e;}if(!dnsAtOpen.equals(dnsProfile))throw new IOException("DNS profile changed");out.writeShort(response.length);out.write(response);out.flush();uploaded.addAndGet(query.length);downloaded.addAndGet(response.length);}}finally{dnsLive.remove(endpoint);}return;
        }
if(dns)host=dnsTarget(dnsAtOpen,host);
        Closeable remote;
        long uploadEpoch=uploadHealth.epoch();
        try { remote = mode == 1 ? dialer.tcp(host, port) : dialer.udp(host, port); }
        catch (IOException e) { out.writeByte(1); out.flush(); return; }
        synchronized (this) {
            if (stopped) { remote.close(); return; }
            live.add(remote);
            if(dns){if(!dnsAtOpen.equals(dnsProfile)){remote.close();throw new IOException("DNS profile changed during dial");}dnsLive.add(endpoint);dnsLive.add(remote);}
        }
        try {
            out.writeByte(0); out.flush();
            endpoint.setReadTimeout(0);
            if (mode == 1) tcp(endpoint, (Socket)remote, in, out,uploadEpoch);
            else udp(endpoint, (DatagramFlow)remote, in, out);
        } finally { live.remove(remote);if(dns){dnsLive.remove(endpoint);dnsLive.remove(remote);}closeQuietly(remote); }
        }finally{dataSlots.release();}
    }
    // Authenticated path measurement is independent of user DNS/DoH policy.
    // Only two fixed reflectors and the fixed example.com question are allowed;
    // this is not a general-purpose way around the configured DNS filter.
    private void pathProbe(Endpoint endpoint,DataInputStream in,DataOutputStream out,String host)throws IOException {
        byte[] question=new byte[]{1,0,0,1,0,0,0,0,0,0,7,'e','x','a','m','p','l','e',3,'c','o','m',0,0,1,0,1};
        endpoint.setReadTimeout(3000);
        long epoch=pathHealth.epoch();
        DatagramFlow flow=dialer.udp(host,53);
        synchronized(this){if(stopped||epoch!=pathHealth.epoch()){flow.close();return;}live.add(flow);probeLive.add(flow);probeLive.add(endpoint);}
        try {
            out.writeByte(0);out.flush();
            byte[] reply=new byte[1500];
            while(!stopped) {
                int size=in.readUnsignedShort();
                if(size!=question.length+2)throw new IOException("invalid path probe size");
                byte[] query=new byte[size];in.readFully(query);
                for(int i=0;i<question.length;i++)if(query[i+2]!=question[i])throw new IOException("invalid path probe question");
                long sent=System.nanoTime();
                flow.socket.send(new DatagramPacket(query,query.length,flow.peer));
                long deadline=sent+TimeUnit.MILLISECONDS.toNanos(800);
                for(;;) {
                    long remaining=deadline-System.nanoTime();if(remaining<=0){pathHealth.observe(epoch,host,System.nanoTime(),0,false);out.writeShort(0);out.flush();break;}
                    flow.socket.setSoTimeout((int)Math.max(1,TimeUnit.NANOSECONDS.toMillis(remaining)));
                    DatagramPacket packet=new DatagramPacket(reply,reply.length);
                    try{flow.socket.receive(packet);}catch(SocketTimeoutException timeout){pathHealth.observe(epoch,host,System.nanoTime(),0,false);out.writeShort(0);out.flush();break;}
                    if(!flow.peer.equals(packet.getSocketAddress())||packet.getLength()<query.length||
                       reply[0]!=query[0]||reply[1]!=query[1]||(reply[2]&128)==0||(reply[3]&15)!=0)continue;
                    long receivedAt=System.nanoTime();pathHealth.observe(epoch,host,receivedAt,receivedAt-sent,true);
                    out.writeShort(packet.getLength());out.write(reply,0,packet.getLength());out.flush();break;
                }
            }
        }finally{pathHealth.observe(epoch,host,System.nanoTime(),0,false);probeLive.remove(endpoint);probeLive.remove(flow);live.remove(flow);closeQuietly(flow);}
    }
    private void tcp(Endpoint endpoint, Socket remote, InputStream in, OutputStream out,long uploadEpoch) throws IOException {
        // EOF from a closed USB sender used to leave a silent Internet peer
        // holding a data slot forever. Preserve half-close response delivery,
        // but release the pair after an idle grace period. Any download progress
        // refreshes the grace period, including long one-way transfers.
        AtomicBoolean uploadEnded=new AtomicBoolean();
        AtomicLong lastActivity=new AtomicLong(System.nanoTime());
        remote.setSoTimeout((int)Math.min(1000,halfClosedIdleMillis));
        OutputStream trackedUpload=new FilterOutputStream(remote.getOutputStream()) {
            public void write(byte[] bytes,int offset,int length)throws IOException{out.write(bytes,offset,length);lastActivity.set(System.nanoTime());}
            public void write(int value)throws IOException{out.write(value);lastActivity.set(System.nanoTime());}
        };
        InputStream trackedDownload=new FilterInputStream(remote.getInputStream()) {
            public int read(byte[] bytes,int offset,int length)throws IOException {
                for(;;)try{int count=in.read(bytes,offset,length);if(count>0)lastActivity.set(System.nanoTime());return count;}
                catch(SocketTimeoutException idle){if(stopped)throw idle;if(uploadEnded.get()&&System.nanoTime()-lastActivity.get()>=TimeUnit.MILLISECONDS.toNanos(halfClosedIdleMillis)){expiredHalfClosed.incrementAndGet();throw idle;}}
            }
        };
        Future<?> upload = workers.submit(() -> {
            try { copy(in, trackedUpload, uploaded,uploadEpoch);lastActivity.set(System.nanoTime());uploadEnded.set(true);remote.shutdownOutput(); }
            catch (IOException | RuntimeException e) { flowFailed(e);closeQuietly(remote); closeQuietly(endpoint); }
        });
        try { copy(trackedDownload, out, downloaded); endpoint.shutdownOutput(); await(upload); }
        finally { closeQuietly(remote); closeQuietly(endpoint); upload.cancel(true); }
    }
    private void udp(Endpoint endpoint, DatagramFlow flow, DataInputStream in, DataOutputStream out) throws IOException {
        DatagramSocket remote = flow.socket;
        remote.setSoTimeout(5000);
        AtomicLong lastActivity = new AtomicLong(System.nanoTime());
        Future<?> upload = workers.submit(() -> {
            byte[] bytes=new byte[1500];
            DatagramPacket packet=new DatagramPacket(bytes,0,flow.peer);
            try {
                while (!stopped) {
                    int length = in.readUnsignedShort();
                    if (length > MAX_DATAGRAM) throw new IOException("oversized datagram");
                    if(bytes.length<length)bytes=new byte[length];
                    in.readFully(bytes,0,length);packet.setData(bytes,0,length);remote.send(packet);
                    uploaded.addAndGet(length);
                    lastActivity.set(System.nanoTime());
                }
            } catch (IOException | RuntimeException e) {flowFailed(e); closeQuietly(remote); }
        });
        try {
            byte[] bytes = new byte[MAX_DATAGRAM];
            DatagramPacket packet = new DatagramPacket(bytes, bytes.length);
            while (!stopped) {
                packet.setLength(bytes.length);
                try { remote.receive(packet); }
                catch (SocketTimeoutException e) {
                    if (System.nanoTime() - lastActivity.get() > TimeUnit.SECONDS.toNanos(60)) throw e;
                    continue;
                }
                if (!flow.peer.equals(packet.getSocketAddress())) continue;
                lastActivity.set(System.nanoTime());
                out.writeShort(packet.getLength()); out.write(packet.getData(), packet.getOffset(), packet.getLength()); out.flush();
                downloaded.addAndGet(packet.getLength());
            }
        } finally { closeQuietly(remote); closeQuietly(endpoint); upload.cancel(true); }
    }
    private static void await(Future<?> f) throws IOException {
        try { f.get(); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException(e); }
        catch (ExecutionException e) { throw new IOException(e.getCause()); }
    }
    private void copy(InputStream in, OutputStream out, AtomicLong counter) throws IOException {
        copy(in,out,counter,uploadHealth.epoch());
    }
    private void copy(InputStream in, OutputStream out, AtomicLong counter,long uploadEpoch) throws IOException {
        UploadHealth.Transfer transfer=counter==uploaded?uploadHealth.open(uploadEpoch):null;
        try {
            byte[] b = new byte[16384]; int n;
            while ((n = in.read(b,0,bulkPacingActive()?4096:b.length)) != -1) {
                if(n==0)continue;
                if(transfer!=null)uploadHealth.queued(transfer,n);
                if(counter==uploaded&&n>1200&&bulkPacingActive()){
                    // Live mode may change after a 16 KiB read. Split locally rather
                    // than dropping bytes or feeding an oversized pacing request.
                    for(int offset=0;offset<n;){int size=Math.min(4096,n-offset);gaming.await(size);writeChunk(out,b,offset,size,counter,transfer);offset+=size;}
                }else writeChunk(out,b,0,n,counter,transfer);
            }
        }finally{if(transfer!=null)uploadHealth.close(transfer);}
    }
    private void writeChunk(OutputStream out,byte[] bytes,int offset,int size,AtomicLong counter,UploadHealth.Transfer transfer)throws IOException {
        if(transfer!=null)uploadHealth.writing(transfer,System.nanoTime(),size);
        boolean accepted=false;
        try{out.write(bytes,offset,size);out.flush();counter.addAndGet(size);accepted=true;}
        finally{if(transfer!=null)uploadHealth.written(transfer,System.nanoTime(),accepted);}
    }
    private static void closeQuietly(Closeable c) { try { c.close(); } catch (IOException | RuntimeException ignored) {} }
    @Override public synchronized void close() {
        stopped = true;
        gaming.clear();gaming.clearAdaptive();pathHealth.clear();uploadHealth.clearWindow();
        for (Closeable c : live) closeQuietly(c);
        workers.shutdownNow();
    }
}
