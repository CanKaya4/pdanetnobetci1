using System.Collections.Concurrent;
using System.IO;
using System.Net;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
namespace TetherMax;
// A client reports completion only after its own browser completes an HTTPS fetch.
internal sealed class HotspotPortal : IAsyncDisposable {
 internal const int LocalTestBytes=1024*1024;
 static readonly byte[] localPayload=new byte[LocalTestBytes];
 readonly TcpListener listener;
 readonly CancellationTokenSource stop=new();
 readonly string nonce=Convert.ToHexString(RandomNumberGenerator.GetBytes(24));
 readonly ConcurrentDictionary<string,DateTimeOffset> verified=new();
 readonly Task loop;readonly bool loopback;readonly SemaphoreSlim slots=new(16),localTestSlots=new(1);
 public IPEndPoint EndPoint=>(IPEndPoint)listener.LocalEndpoint;
 public IReadOnlyDictionary<string,DateTimeOffset> Verified=>verified;
 public HotspotPortal(IPAddress address,int port=80){loopback=IPAddress.IsLoopback(address);listener=new(address,port);listener.Start(16);loop=Run();}
 async Task Run(){try{while(!stop.IsCancellationRequested){var client=await listener.AcceptTcpClientAsync(stop.Token);if(slots.Wait(0))_=Serve(client);else client.Dispose();}}catch(OperationCanceledException){}catch(SocketException) when(stop.IsCancellationRequested){} }
 async Task Serve(TcpClient client){using(client){using var timeout=CancellationTokenSource.CreateLinkedTokenSource(stop.Token);timeout.CancelAfter(TimeSpan.FromSeconds(8));try{
  var stream=client.GetStream();using var reader=new StreamReader(stream,Encoding.ASCII,false,1024,true);
  string? request=await reader.ReadLineAsync(timeout.Token);if(request==null)return;
  int total=request.Length;string? line;do{line=await reader.ReadLineAsync(timeout.Token);total+=line?.Length??0;if(total>8192)return;}while(!string.IsNullOrEmpty(line));
  var remote=((IPEndPoint)client.Client.RemoteEndPoint!).Address;
  if(loopback?!IPAddress.IsLoopback(remote):!remote.ToString().StartsWith("192.168.137.",StringComparison.Ordinal))return;
  if(request=="GET /local/"+nonce+" HTTP/1.1") {
   if(!localTestSlots.Wait(0)){await Respond(stream,"429 Too Many Requests","text/plain",Array.Empty<byte>(),timeout.Token);return;}
   try{await Respond(stream,"200 OK","application/octet-stream",localPayload,timeout.Token);}finally{localTestSlots.Release();}
   return;
  }
  bool accepted=request=="POST /verified/"+nonce+" HTTP/1.1";
  if(accepted)verified[remote.ToString()]=DateTimeOffset.UtcNow;
  if(!accepted && request!="GET / HTTP/1.1") {await Respond(stream,"404 Not Found","text/plain",Array.Empty<byte>(),timeout.Token);return;}
  await Respond(stream,"200 OK","text/html; charset=utf-8",Encoding.UTF8.GetBytes(accepted?"OK":Page()),timeout.Token);
 }catch(Exception e) when(e is IOException or SocketException or OperationCanceledException){} finally{slots.Release();} }}
 static async Task Respond(NetworkStream stream,string status,string type,byte[] bytes,CancellationToken token){
  string header="HTTP/1.1 "+status+"\r\nContent-Type: "+type+"\r\nCache-Control: no-store, no-transform\r\nConnection: close\r\nContent-Length: "+bytes.Length+"\r\n\r\n";
  await stream.WriteAsync(Encoding.ASCII.GetBytes(header),token);if(bytes.Length>0)await stream.WriteAsync(bytes,token);
 }
 string Page()=>"""
<!doctype html><html lang="tr"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>TetherMax bağlantı kontrolü</title><style>body{background:#0c1424;color:#e5effa;font:18px system-ui;max-width:560px;margin:8vh auto;padding:24px}button{background:#55dce7;border:0;border-radius:14px;padding:16px;font-size:18px}p{line-height:1.6}</style><h1>TetherMax</h1>
<h2>Wi-Fi bağlantısı</h2><p id="wifi-status" role="status">Bu cihazla TetherMax bilgisayarı arasındaki hızı ölçün. Mobil veri kullanılmaz.</p><button id="wifi">Yerel Wi-Fi hızını ölç</button>
<h2>İnternet erişimi</h2><p id="internet-status" role="status">Bu cihazdan bir HTTPS adresine erişimi kontrol edin.</p><button id="internet">İnterneti kontrol et</button>
<script>
function bind(id,waiting,action,failure){
 const button=document.getElementById(id),status=document.getElementById(id+'-status');
 button.onclick=async function(){
  button.disabled=true;status.textContent=waiting;
  const control=typeof AbortController==='undefined'?null:new AbortController();
  const timer=control?setTimeout(()=>control.abort(),12000):null;
  try{status.textContent=await action(control?control.signal:undefined);}
  catch(e){status.textContent=failure;}
  finally{if(timer)clearTimeout(timer);button.disabled=false;}
 };
}
bind('wifi','Yerel Wi-Fi ölçülüyor…',async signal=>{
 const start=performance.now();
 const result=await fetch('/local/NONCE',{cache:'no-store',signal});
 if(result.status===429)return 'Başka bir cihaz Wi-Fi ölçümü yapıyor. Biraz sonra tekrar deneyin.';
 if(!result.ok)throw new Error();
 const bytes=(await result.arrayBuffer()).byteLength;
 const elapsed=performance.now()-start;
 if(bytes!==TEST_BYTES||elapsed<=0)throw new Error();
 return 'Yerel Wi-Fi: yaklaşık '+(bytes*8/elapsed/1000).toFixed(1)+' Mbps. Bu sonuç internet hızını ölçmez.';
},'Yerel Wi-Fi testi tamamlanamadı. Bilgisayara yaklaşarak tekrar deneyin.');
bind('internet','HTTPS bağlantısı sınanıyor…',async signal=>{
 await fetch('https://www.gstatic.com/generate_204?t='+Date.now(),{mode:'no-cors',cache:'no-store',credentials:'omit',referrerPolicy:'no-referrer',signal});
 const ack=await fetch('/verified/NONCE',{method:'POST',cache:'no-store',signal});
 if(!ack.ok)throw new Error();
 return 'Bu cihazda HTTPS erişimi doğrulandı. Yayın hızını denemek için bir video açın.';
},'Bu cihazın HTTPS kontrolü tamamlanamadı. Yerel Wi-Fi ölçümüyle bağlantının hangi bölümünün yavaş olduğunu karşılaştırın.');
</script></html>
""".Replace("NONCE",nonce).Replace("TEST_BYTES",LocalTestBytes.ToString(System.Globalization.CultureInfo.InvariantCulture));
 public async ValueTask DisposeAsync(){stop.Cancel();listener.Stop();await loop;stop.Dispose();}
}
