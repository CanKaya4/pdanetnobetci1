package io.tethermax.engine;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;

public final class PathProbeTest {
    static final String TOKEN="aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    static void require(boolean condition,String message){if(!condition)throw new AssertionError(message);}
    static Socket connect(Relay relay,String host,int port)throws Exception{
        try(ServerSocket listen=new ServerSocket(0,4,InetAddress.getLoopbackAddress())){
            Socket client=new Socket(InetAddress.getLoopbackAddress(),listen.getLocalPort());
            Socket server=listen.accept();client.setSoTimeout(2000);
            relay.accept(new Relay.Endpoint(){
                public InputStream input()throws IOException{return server.getInputStream();}
                public OutputStream output()throws IOException{return server.getOutputStream();}
                public void shutdownOutput()throws IOException{server.shutdownOutput();}
                public void setReadTimeout(int ms)throws IOException{server.setSoTimeout(ms);}
                public void close()throws IOException{server.close();}
            });
            DataOutputStream out=new DataOutputStream(client.getOutputStream());
            out.write(new byte[]{'T','M','A','X',1});out.write(TOKEN.getBytes(StandardCharsets.US_ASCII));
            out.writeByte(4);out.writeShort(host.length());out.write(host.getBytes(StandardCharsets.US_ASCII));out.writeShort(port);out.flush();
            return client;
        }
    }
    public static void main(String[] args)throws Exception{
        BlockingQueue<String> targets=new LinkedBlockingQueue<>();
        try(DatagramSocket echo=new DatagramSocket(new InetSocketAddress(InetAddress.getLoopbackAddress(),0))){
            echo.setSoTimeout(2000);
            Relay.Dialer dialer=new Relay.Dialer(){
                public Socket tcp(String h,int p)throws IOException{throw new IOException("unused");}
                public boolean encryptedDns(){return true;}
                public byte[] dns(String p,byte[] q)throws IOException{throw new AssertionError("path RTT used DoH");}
                public Relay.DatagramFlow udp(String h,int p)throws IOException{
                    targets.add(h+":"+p);
                    return new Relay.DatagramFlow(new DatagramSocket(new InetSocketAddress(InetAddress.getLoopbackAddress(),0)),new InetSocketAddress(InetAddress.getLoopbackAddress(),echo.getLocalPort()));
                }
            };
            try(Relay relay=new Relay(dialer,TOKEN)){
                relay.setDnsProfile("adguard");
                try(Socket rejected=connect(relay,"127.0.0.1",53)){require(rejected.getInputStream().read()==3,"unapproved reflector accepted");}
                try(Socket rejected=connect(relay,"1.1.1.1",443)){require(rejected.getInputStream().read()==3,"unapproved probe port accepted");}
                try(Socket client=connect(relay,"1.1.1.1",53)){
                    require(client.getInputStream().read()==0,"probe rejected");
                    require("1.1.1.1:53".equals(targets.poll(1,TimeUnit.SECONDS)),"DNS filtering redirected the RTT probe");
                    DataOutputStream out=new DataOutputStream(client.getOutputStream());
                    DataInputStream in=new DataInputStream(client.getInputStream());
                    byte[] query=new byte[]{4,2,1,0,0,1,0,0,0,0,0,0,7,'e','x','a','m','p','l','e',3,'c','o','m',0,0,1,0,1};
                    for(int i=0;i<2;i++){
                        query[1]=(byte)i;out.writeShort(query.length);out.write(query);out.flush();
                        DatagramPacket packet=new DatagramPacket(new byte[128],128);echo.receive(packet);
                        packet.getData()[2]=(byte)129;packet.getData()[7]=1;echo.send(packet);
                        int n=in.readUnsignedShort();byte[] response=new byte[n];in.readFully(response);
                        require(n==query.length&&response[1]==(byte)i,"probe association did not preserve packet framing");
                        relay.setDnsProfile("family");
                    }
                    out.writeShort(query.length);out.write(query);out.flush();
                    require(in.readUnsignedShort()==0,"lost UDP response was not explicitly reported as a timeout");
                    echo.receive(new DatagramPacket(new byte[128],128)); // Discard the intentionally unanswered query.
                    query[14]='z';out.writeShort(query.length);out.write(query);out.flush();
                    require(in.read()==-1,"arbitrary question allowed through measurement channel");
                }
                try(Socket first=connect(relay,"1.1.1.1",53);Socket second=connect(relay,"8.8.8.8",53)){
                    require(first.getInputStream().read()==0&&second.getInputStream().read()==0,"dual path fixtures rejected");
                    byte[] query=new byte[]{8,2,1,0,0,1,0,0,0,0,0,0,7,'e','x','a','m','p','l','e',3,'c','o','m',0,0,1,0,1};
                    for(int i=0;i<6;i++)for(Socket client:new Socket[]{first,second}){
                        query[1]=(byte)i;DataOutputStream out=new DataOutputStream(client.getOutputStream());
                        out.writeShort(query.length);out.write(query);out.flush();
                        DatagramPacket packet=new DatagramPacket(new byte[128],128);echo.receive(packet);
                        packet.getData()[2]=(byte)129;packet.getData()[7]=1;echo.send(packet);
                        DataInputStream in=new DataInputStream(client.getInputStream());int n=in.readUnsignedShort();byte[] response=new byte[n];in.readFully(response);
                        require(n==query.length,"dual path framing");
                    }
                    require(relay.pathHealth().valid,"local dual path RTT did not become trusted after warm-up");
                    require(relay.controlStatus().contains("\"phonePathValid\":true"),"passive path status missing");
                    relay.updateAdaptiveUpload(1,1000);require(relay.adaptiveUploadMbps()==1,"adaptive lease missing");
                    relay.setMode("streaming");require(relay.adaptiveUploadMbps()==0,"manual mode retained adaptive cap");
                    relay.updateAdaptiveUpload(1,1000);require(relay.adaptiveUploadMbps()==0,"late decision overrode manual mode");
                    relay.setMode("auto");relay.updateAdaptiveUpload(1,1000);
                    relay.clearGamingSession();require(!relay.pathHealth().valid&&relay.adaptiveUploadMbps()==0,"network reset retained old evidence/budget");
                    require(first.getInputStream().read()==-1&&second.getInputStream().read()==-1,"network reset left old probe associations open");
                }
            }
        }
        System.out.println("PASS loopback cellular path probes: filter isolation, fixed target/question, persistent socket, DNS changes and malformed request rejection");
    }
}
