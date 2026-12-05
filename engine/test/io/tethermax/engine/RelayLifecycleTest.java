package io.tethermax.engine;

import java.io.*;
import java.net.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Closed USB senders must not retain silent remote TCP flows forever. */
public final class RelayLifecycleTest {
 private static final String TOKEN="0123456789abcdef0123456789abcdef";
 static final class Endpoint implements Relay.Endpoint {
  final InputStream input;final ByteArrayOutputStream output=new ByteArrayOutputStream();
  final CountDownLatch closed=new CountDownLatch(1);
  Endpoint()throws IOException{this(false);}
  Endpoint(boolean held)throws IOException{ByteArrayOutputStream b=new ByteArrayOutputStream();DataOutputStream w=new DataOutputStream(b);w.writeBytes("TMAX");w.writeByte(1);w.writeBytes(TOKEN);w.writeByte(1);w.writeShort(9);w.writeBytes("127.0.0.1");w.writeShort(443);InputStream header=new ByteArrayInputStream(b.toByteArray());input=held?new SequenceInputStream(header,new InputStream(){public int read()throws IOException{try{closed.await();return -1;}catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException(e);}}}):header;}
  public InputStream input(){return input;}public OutputStream output(){return output;}
  public void setReadTimeout(int value){}public void shutdownOutput(){}public void close(){closed.countDown();}
 }
 static final class SilentSocket extends Socket {
  final AtomicBoolean closed=new AtomicBoolean();volatile int timeout=0;
  public void setSoTimeout(int value){timeout=value;}
  public InputStream getInputStream(){return new InputStream(){public int read()throws IOException{try{if(timeout==0){while(!closed.get())Thread.sleep(10);return -1;}Thread.sleep(timeout);}catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException(e);}if(closed.get())return -1;throw new SocketTimeoutException();}};}
  public OutputStream getOutputStream(){return new ByteArrayOutputStream();}
  public void shutdownOutput(){}public void close(){closed.set(true);}
 }
 public static void main(String[] args)throws Exception {
  Relay.Dialer dialer=new Relay.Dialer(){public Socket tcp(String h,int p){return new SilentSocket();}public Relay.DatagramFlow udp(String h,int p)throws IOException{throw new IOException("unused");}};
  try(Relay relay=new Relay(dialer,TOKEN,20)){
   for(int i=0;i<160;i++){Endpoint e=new Endpoint();relay.accept(e);
    if(!e.closed.await(2,TimeUnit.SECONDS))throw new AssertionError("closed sender retains silent TCP flow "+i);
   }
   if(!relay.controlStatus().contains("\"activeDataFlows\":0"))throw new AssertionError("data slot retained");
   if(!relay.controlStatus().contains("\"expiredHalfClosed\":160"))throw new AssertionError("expiry not counted");
  }
  try(Relay relay=new Relay(dialer,TOKEN)){
   for(int i=0;i<160;i++){
    Endpoint e=new Endpoint(true);relay.accept(e);long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(2);
    while(e.output.size()==0&&System.nanoTime()<deadline)Thread.sleep(1);
    if(e.output.size()!=1||e.output.toByteArray()[0]!=0)throw new AssertionError("concurrent flow rejected at "+i);
   }
   if(!relay.controlStatus().contains("\"activeDataFlows\":160"))throw new AssertionError("concurrent acceptance not observed");
   if(!relay.controlStatus().contains("\"rejectedDataFlows\":0"))throw new AssertionError("capacity rejection");
  }
  InetAddress loop=InetAddress.getLoopbackAddress();
  try(ServerSocket server=new ServerSocket(0,1,loop)) {
   Thread sender=new Thread(()->{try(Socket s=server.accept()){while(s.getInputStream().read()!=-1){}for(int i=0;i<64;i++){s.getOutputStream().write(i);s.getOutputStream().flush();Thread.sleep(10);}}catch(Exception e){throw new RuntimeException(e);}});sender.setDaemon(true);sender.start();
   Relay.Dialer progress=new Relay.Dialer(){public Socket tcp(String h,int p)throws IOException{return new Socket(loop,server.getLocalPort());}public Relay.DatagramFlow udp(String h,int p)throws IOException{throw new IOException("unused");}};
   try(Relay relay=new Relay(progress,TOKEN,100)){
    Endpoint e=new Endpoint();relay.accept(e);
    if(!e.closed.await(3,TimeUnit.SECONDS))throw new AssertionError("download did not complete");
    byte[] reply=e.output.toByteArray();if(reply.length!=65)throw new AssertionError("active half-closed download truncated: "+reply.length);
    for(int i=0;i<64;i++)if((reply[i+1]&255)!=i)throw new AssertionError("download byte corruption");
    if(!relay.controlStatus().contains("\"expiredHalfClosed\":0"))throw new AssertionError("active download expired");
   }
  }
  System.out.println("PASS closed sender releases silent TCP flow; no internet or Android used");
 }
}
