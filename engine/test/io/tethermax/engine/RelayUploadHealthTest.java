package io.tethermax.engine;

import java.io.*;
import java.net.*;
import java.util.Arrays;
import java.util.concurrent.*;

/** A deterministic blocked socket write must remain observable and release cleanly. */
public final class RelayUploadHealthTest {
    private static final String TOKEN="0123456789abcdef0123456789abcdef";
    private static void check(boolean value,String message){if(!value)throw new AssertionError(message);}
    private static final class Peer extends Socket {
        final CountDownLatch writing=new CountDownLatch(1),release=new CountDownLatch(1),finished=new CountDownLatch(1);
        final ByteArrayOutputStream accepted=new ByteArrayOutputStream();
        final boolean fail;
        Peer(boolean fail){this.fail=fail;}
        public void setSoTimeout(int millis){}
        public OutputStream getOutputStream(){return new OutputStream(){
            public void write(int value)throws IOException{write(new byte[]{(byte)value},0,1);}
            public void write(byte[] bytes,int offset,int size)throws IOException{
                writing.countDown();
                try{if(!release.await(3,TimeUnit.SECONDS))throw new IOException("test release missing");}
                catch(InterruptedException stopped){Thread.currentThread().interrupt();throw new IOException(stopped);}
                if(fail)throw new IOException("synthetic failed socket write");
                accepted.write(bytes,offset,size);
            }
        };}
        public InputStream getInputStream(){return new InputStream(){public int read()throws IOException{
            try{if(!finished.await(4,TimeUnit.SECONDS))throw new IOException("test finish missing");return -1;}
            catch(InterruptedException stopped){Thread.currentThread().interrupt();throw new IOException(stopped);}
        }};}
        public void shutdownOutput(){finished.countDown();}
        public void close(){release.countDown();finished.countDown();}
    }
    private static final class Endpoint implements Relay.Endpoint {
        final ByteArrayInputStream input;
        final ByteArrayOutputStream output=new ByteArrayOutputStream();
        final CountDownLatch closed=new CountDownLatch(1);
        Endpoint(byte[] payload)throws IOException{this(payload,1,443);}
        Endpoint(byte[] payload,int mode,int port)throws IOException{
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();DataOutputStream header=new DataOutputStream(bytes);
            header.writeBytes("TMAX");header.writeByte(1);header.writeBytes(TOKEN);header.writeByte(mode);
            header.writeShort(9);header.writeBytes("127.0.0.1");header.writeShort(port);header.write(payload);
            input=new ByteArrayInputStream(bytes.toByteArray());
        }
        public InputStream input(){return input;}public OutputStream output(){return output;}
        public void shutdownOutput(){}public void setReadTimeout(int millis){}
        public void close(){closed.countDown();}
    }
    public static void main(String[] args)throws Exception {
        for(boolean fail:new boolean[]{false,true}){
            Peer peer=new Peer(fail);
            Relay.Dialer dialer=new Relay.Dialer(){
                public Socket tcp(String host,int port){return peer;}
                public Relay.DatagramFlow udp(String host,int port)throws IOException{throw new IOException("unused");}
            };
            try(Relay relay=new Relay(dialer,TOKEN)){
                byte[] payload=new byte[16384];new java.util.Random(17).nextBytes(payload);
                Endpoint endpoint=new Endpoint(payload);relay.accept(endpoint);
                check(peer.writing.await(2,TimeUnit.SECONDS),"upload did not reach socket boundary");
                long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(1);
                UploadHealth.Snapshot snapshot;
                do{snapshot=relay.uploadHealth();if(snapshot.oldestWriteMs>=100)break;Thread.sleep(5);}while(System.nanoTime()<until);
                check(snapshot.pendingBytes==payload.length&&snapshot.socketPendingBytes==payload.length,"exact in-flight batch");
                check(snapshot.oldestWriteMs>=100&&snapshot.acceptedBytes==0,"blocked write not mistaken for completed traffic");
                String status=relay.controlStatus();
                check(status.contains("\"phoneUploadMetric\":\"tcp-socket-acceptance\"")&&status.contains("\"phoneUploadPendingBytes\":16384"),"control remains available while socket blocks");
                peer.release.countDown();check(endpoint.closed.await(2,TimeUnit.SECONDS),"upload did not cleanly terminate");
                until=System.nanoTime()+TimeUnit.SECONDS.toNanos(1);
                do{snapshot=relay.uploadHealth();if(snapshot.pendingBytes==0)break;Thread.sleep(2);}while(System.nanoTime()<until);
                check(snapshot.pendingBytes==0&&snapshot.activeWrites==0,"closed upload retains pending accounting");
                check(snapshot.acceptedBytes==(fail?0:payload.length),"only successful socket write counted");
                if(!fail)check(Arrays.equals(payload,peer.accepted.toByteArray()),"socket payload integrity");
            }
        }
        Relay.Dialer failedDns=new Relay.Dialer(){
            public Socket tcp(String host,int port)throws IOException{throw new IOException("unused");}
            public Relay.DatagramFlow udp(String host,int port)throws IOException{throw new IOException("unused");}
            public boolean encryptedDns(){return true;}
            public byte[] dns(String profile,byte[] query)throws IOException{throw new IOException("synthetic DNS failure");}
            public String networkInfo(){return "CELLULAR Network 42 / rmnet0";}
        };
        try(Relay relay=new Relay(failedDns,TOKEN)){
            relay.setDnsProfile("cloudflare");
            byte[] query=new byte[14];query[1]=12;
            Endpoint endpoint=new Endpoint(query,2,53);relay.accept(endpoint);
            check(endpoint.closed.await(2,TimeUnit.SECONDS),"DNS fixture did not finish");
            String status=relay.controlStatus();
            check(status.contains("\"networkIdentity\":\"CELLULAR Network 42 / rmnet0\""),"stable network identity missing");
            check(status.contains("DNS-over-HTTPS hatası"),"fixture DNS diagnostic missing");
        }
        System.out.println("PASS relay blocked/failing socket upload remains observable without holding control lock; acceptance and cleanup exact");
    }
}
