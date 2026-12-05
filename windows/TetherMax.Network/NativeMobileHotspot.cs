using System.Text.Json;
using Windows.Networking.Connectivity;
using Windows.Networking.NetworkOperators;
namespace TetherMax.Network;

// Mobile Hotspot owns NAT/DHCP. Never call legacy EnableSharing over its live
// provider; validate the exact source manager and owned private gateway instead.
// Its durable intent is recovered by the same guardian as the Wintun source.
public static class NativeMobileHotspot {
 sealed class SourceUnavailableException : IOException {
  public SourceUnavailableException():base("Doğrulanmış Wintun bağlantı profili bulunamadı. USB bağlantısını yeniden kurun."){}
 }
 public static bool IsTransientObservation(Exception error)=>error is SourceUnavailableException;
 public sealed record Request(string Ssid,string Password,int Band,bool PreferFast=false);
 public sealed record Started(Guid Adapter,int Band);
 sealed record Ownership(Guid Source,string Ssid,int Band,bool TimeoutWasEnabled=false);
 static NetworkOperatorTetheringManager Manager(Plan p) {
  var profiles=NetworkInformation.GetConnectionProfiles().Where(c=>c.NetworkAdapter?.NetworkAdapterId==p.AdapterGuid).ToArray();
  if(profiles.Length==0)throw new SourceUnavailableException();
  if(profiles.Length!=1)throw new IOException("Wintun bağlantı profili belirsiz; ağ koruması tutuldu.");
  var capability=NetworkOperatorTetheringManager.GetTetheringCapabilityFromConnectionProfile(profiles[0]);
  if(capability!=TetheringCapability.Enabled)throw new IOException("Windows hotspot kullanılamıyor: "+capability);
  return NetworkOperatorTetheringManager.CreateFromConnectionProfile(profiles[0]);
 }
 static Ownership? Read(Journal j,Plan p) {
  if(!File.Exists(j.PathFor("mobile-hotspot.json")))return null;
  var o=JsonSerializer.Deserialize<Ownership>(j.ReadPublished("mobile-hotspot.json"))??throw new IOException("Hotspot intent missing");
  if(o.Source!=p.AdapterGuid||o.Ssid.Length is <1 or >32||o.Band is <0 or >2)throw new IOException("Invalid mobile hotspot ownership");return o;
 }
 static void Match(NetworkOperatorTetheringManager m,Ownership o) {
  var c=m.GetCurrentAccessPointConfiguration();
  if(c.Ssid!=o.Ssid||(int)c.Band!=o.Band)throw new IOException("Hotspot configuration changed; recovery guard retained");
 }
 public static TetheringWiFiBand SelectBand(int band,bool preferFast,Func<TetheringWiFiBand,bool> supported) {
  if(band is <0 or >2 || (preferFast&&band!=1))throw new IOException("Geçersiz Wi-Fi bandı.");
  if(preferFast&&supported(TetheringWiFiBand.FiveGigahertz))return TetheringWiFiBand.FiveGigahertz;
  var requested=(TetheringWiFiBand)band;
  if(supported(requested))return requested;
  throw new IOException("Seçilen Wi-Fi bandı bu adaptörde desteklenmiyor.");
 }
 // The 19041 projection predates these documented WinRT ABI values.
 const TetheringOperationStatus RadioRestriction=(TetheringOperationStatus)10,BandInterference=(TetheringOperationStatus)11;
 public static bool CanRetryBand(bool preferFast,TetheringWiFiBand band,TetheringOperationStatus status,TetheringOperationalState state) =>
  preferFast&&band==TetheringWiFiBand.FiveGigahertz&&state==TetheringOperationalState.Off&&
  status is RadioRestriction or BandInterference;

 public static Started Start(Journal j,Plan p,Request request,NativeBackend backend) {
  p.Validate();
  if(j.Completed||!ProcessIdentity.Alive(p.GuardianPid,p.GuardianStart)||!ProcessIdentity.Alive(p.WorkerPid,p.WorkerStart))throw new IOException("Etkin USB oturumu yok.");
  using(var h=JsonDocument.Parse(j.ReadPublished("windows-connectivity.json")))OwnedSharing.ValidateSource(h.RootElement,p);
  if(System.Text.Encoding.UTF8.GetByteCount(request.Ssid) is <1 or >32||request.Password.Length is <8 or >63||request.Password.Any(c=>c<32||c>126)||request.Band is <0 or >2)throw new IOException("Ağ adı, parola veya bant geçersiz.");
  var previous=OwnedSharing.Read(j,p);if(previous!=null&&!previous.NativeManaged)throw new IOException("Yeni hotspot sağlayıcısı için USB bağlantısını yeniden kurun.");
  var m=Manager(p);
  if(m.TetheringOperationalState!=TetheringOperationalState.Off)throw new IOException("Başka bir hotspot açık. Önce onu durdurun.");
  void RequireNoExistingShare()=>NativeBackend.PowerShell(OwnedSharing.Connections+"if(@($connections|Where-Object {$m.INetSharingConfigurationForINetConnection($_).SharingEnabled}).Count){throw 'Existing ICS configuration must not be replaced'}");
  RequireNoExistingShare();
  var config=new NetworkOperatorTetheringAccessPointConfiguration{Ssid=request.Ssid,Passphrase=request.Password};
  bool Supported(TetheringWiFiBand band)=>config.IsBandSupportedAsync(band).AsTask().GetAwaiter().GetResult();
  config.Band=SelectBand(request.Band,request.PreferFast,Supported);
  var o=new Ownership(p.AdapterGuid,request.Ssid,(int)config.Band,NetworkOperatorTetheringManager.IsNoConnectionsTimeoutEnabled());
  void RecordIntent() {
   string staged="mobile-hotspot-"+Guid.NewGuid().ToString("N")+".json";
   j.WriteNew(staged,JsonSerializer.Serialize(o));File.Move(j.PathFor(staged),j.PathFor("mobile-hotspot.json"),true);
  }
  RecordIntent();File.Delete(j.PathFor("sharing-disabled"));
  try {
   if(o.TimeoutWasEnabled)NetworkOperatorTetheringManager.DisableNoConnectionsTimeout();
   NetworkOperatorTetheringOperationResult Attempt(){m.ConfigureAccessPointAsync(config).AsTask().GetAwaiter().GetResult();Match(m,o);return m.StartTetheringAsync().AsTask().GetAwaiter().GetResult();}
   var result=Attempt();
   if(CanRetryBand(request.PreferFast,config.Band,result.Status,m.TetheringOperationalState)&&Supported(TetheringWiFiBand.TwoPointFourGigahertz)) {
    // Retry only when Windows confirms that no hotspot is running and the
    // failure concerns the radio band. Persist the new intent before applying it.
    RequireNoExistingShare();
    config.Band=TetheringWiFiBand.TwoPointFourGigahertz;o=o with{Band=(int)config.Band};RecordIntent();result=Attempt();
   }
   if(result.Status!=TetheringOperationStatus.Success)throw new IOException("Windows hotspot başlatılamadı: "+result.Status+" "+result.AdditionalErrorMessage);
   Observe(j,p);
   string json=NativeBackend.PowerShell("$until=[DateTime]::UtcNow.AddSeconds(15);do{$a=@(Get-NetAdapter -IncludeHidden|Where-Object {$_.InterfaceDescription -like '*Wi-Fi Direct*' -and $_.Status -eq 'Up'});if($a.Count -eq 1){break};Start-Sleep -Milliseconds 250}while([DateTime]::UtcNow -lt $until);if($a.Count -ne 1){throw 'Hotspot adapter not ready'};([guid]$a[0].InterfaceGuid).ToString('D')");
   Guid adapter=Guid.Parse(json.Trim());
   OwnedSharing.Start(j,p,adapter,backend,true);return new(adapter,o.Band);
  }catch{OwnedSharing.Stop(j,p,backend);throw;}
 }
 public static void Observe(Journal j,Plan p) {
  var o=Read(j,p)??throw new IOException("Hotspot ownership missing");var m=Manager(p);Match(m,o);
  if(m.TetheringOperationalState!=TetheringOperationalState.On)throw new IOException("Windows hotspot kapandı.");
 }
 public static string PrivateReadinessScript(SharingState s)=>
  "$a=@(Get-NetAdapter -IncludeHidden|Where-Object {[guid]$_.InterfaceGuid -eq [guid]'"+s.PrivateGuid+"'});"+
  "[pscustomobject]@{PrivateNetwork=[bool]($a.Count -eq 1 -and $a[0].ifIndex -eq "+s.PrivateIndex+" -and $a[0].Status -eq 'Up' -and $a[0].InterfaceDescription -like '*Wi-Fi Direct*');Gateway=[bool](@(Get-NetIPAddress -InterfaceIndex "+s.PrivateIndex+" -AddressFamily IPv4|Where-Object {$_.IPAddress -eq '192.168.137.1' -and $_.PrefixLength -eq 24}).Count -eq 1)}|ConvertTo-Json -Compress";
 sealed record PrivateReadiness(bool PrivateNetwork,bool Gateway);
 public static OwnedSharing.Readiness Readiness(Journal j,Plan p,SharingState s) {
  s.Validate(p);if(!s.NativeManaged)throw new IOException("Native hotspot ownership required");
  Observe(j,p); // Exact owned source profile + SSID/band + operational state.
  var privateState=JsonSerializer.Deserialize<PrivateReadiness>(NativeBackend.PowerShell(PrivateReadinessScript(s)))??throw new IOException("Wi-Fi ağ geçidi bilgisi alınamadı.");
  return new(true,privateState.PrivateNetwork,privateState.Gateway);
 }
 public static object[] Clients(Journal j,Plan p,uint index){
  var o=Read(j,p)??throw new IOException("Hotspot ownership missing");var m=Manager(p);Match(m,o);
  var peers=m.GetTetheringClients();Dictionary<string,string[]> neighbors;try{neighbors=HotspotNeighbors.Read(index);}catch{neighbors=new();}
  return peers.Select(c=>{string key=c.MacAddress.Replace(":","").Replace("-","").ToUpperInvariant();return (object)new{mac=c.MacAddress,names=c.HostNames.Select(h=>h.CanonicalName).Concat(neighbors.TryGetValue(key,out var ips)?ips:Array.Empty<string>()).Distinct().ToArray()};}).ToArray();
 }

 public static string VerifyStoppedScript(Guid privateGuid) {
  if(privateGuid==Guid.Empty)throw new IOException("Owned hotspot identity required");
  return OwnedSharing.Connections+"if(@($connections|Where-Object {$m.INetSharingConfigurationForINetConnection($_).SharingEnabled}).Count){throw 'ICS still enabled; guard retained'};"+
   "$a=@(Get-NetAdapter -IncludeHidden|Where-Object {[guid]$_.InterfaceGuid -eq [guid]'"+privateGuid+"'});if($a.Count -gt 1 -or @($a|Where-Object {$_.Status -eq 'Up'}).Count){throw 'Hotspot still active; guard retained'};";
 }
 public static string StopOrphanedScript(Plan p,SharingState s) {
  s.Validate(p);
  if(!s.NativeManaged)throw new IOException("Native hotspot ownership required");
  // The original source profile may be gone. Match BOTH interface identity
  // and ICS role before disabling anything; never adopt another live share.
  return OwnedSharing.Connections+
   "foreach($c in $connections){$cfg=$m.INetSharingConfigurationForINetConnection($c);if(!$cfg.SharingEnabled){continue};$g=[guid]$m.NetConnectionProps($c).Guid;"+
   "if(($g -eq [guid]'"+p.AdapterGuid+"' -and $cfg.SharingConnectionType -eq 0) -or ($g -eq [guid]'"+s.PrivateGuid+"' -and $cfg.SharingConnectionType -eq 1)){continue};throw 'Foreign ICS configuration; guard retained'};"+
   "foreach($id in @('"+s.PrivateGuid+"','"+p.AdapterGuid+"')){foreach($c in $connections){if([guid]$m.NetConnectionProps($c).Guid -eq [guid]$id){$cfg=$m.INetSharingConfigurationForINetConnection($c);if($cfg.SharingEnabled){$cfg.DisableSharing()}}}};"+
   "$until=[DateTime]::UtcNow.AddSeconds(5);do{$a=@(Get-NetAdapter -IncludeHidden|Where-Object {[guid]$_.InterfaceGuid -eq [guid]'"+s.PrivateGuid+"'});if(!@($a|Where-Object {$_.Status -eq 'Up'}).Count){break};Start-Sleep -Milliseconds 100}while([DateTime]::UtcNow -lt $until);"+
   VerifyStoppedScript(s.PrivateGuid);
 }
 public static void Stop(Journal j,Plan p) {
  var o=Read(j,p);if(o==null)return;
  NetworkOperatorTetheringManager m;
  try{m=Manager(p);}
  catch(SourceUnavailableException){
   // A dead worker removes its Wintun/NLA profile. Windows may already have
   // stopped the associated hotspot, so the missing source is not itself proof
   // that cleanup failed. Require both ICS off and the exact private link down.
   var s=OwnedSharing.Read(j,p);
   if(s==null||!s.NativeManaged)throw;
   new NativeBackend(j).SharingCommands(StopOrphanedScript(p,s),false);
   if(o.TimeoutWasEnabled)NetworkOperatorTetheringManager.EnableNoConnectionsTimeout();
   return;
  }
  if(m.TetheringOperationalState==TetheringOperationalState.Off){if(o.TimeoutWasEnabled)NetworkOperatorTetheringManager.EnableNoConnectionsTimeout();return;}
  Match(m,o);var result=m.StopTetheringAsync().AsTask().GetAwaiter().GetResult();
  if(result.Status!=TetheringOperationStatus.Success||m.TetheringOperationalState!=TetheringOperationalState.Off)throw new IOException("Windows hotspot durdurulamadı: "+result.Status);
  if(o.TimeoutWasEnabled)NetworkOperatorTetheringManager.EnableNoConnectionsTimeout();
 }
}
