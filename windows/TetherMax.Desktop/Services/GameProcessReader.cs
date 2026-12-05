using System.Diagnostics;
using System.IO;
using System.Runtime.InteropServices;
using System.Text;
using Microsoft.Win32.SafeHandles;
namespace TetherMax;

internal static class GameProcessReader {
 [DllImport("kernel32.dll",SetLastError=true)]static extern SafeProcessHandle OpenProcess(uint access,bool inherit,uint id);
 [DllImport("kernel32.dll",CharSet=CharSet.Unicode,SetLastError=true)]static extern bool QueryFullProcessImageName(SafeProcessHandle process,uint flags,StringBuilder path,ref int length);
 [DllImport("kernel32.dll",SetLastError=true)]static extern bool GetProcessTimes(SafeProcessHandle process,out long created,out long exited,out long kernel,out long user);
 [DllImport("kernel32.dll",SetLastError=true)]static extern bool GetExitCodeProcess(SafeProcessHandle process,out uint exitCode);
 internal static bool IsRunning(SafeProcessHandle process){if(!GetExitCodeProcess(process,out uint exitCode))throw new System.ComponentModel.Win32Exception(Marshal.GetLastWin32Error());return exitCode==259;} // STILL_ACTIVE
 internal static (FocusProcess[] Processes,int Unavailable) Scan(string[] selected){
  var scan=ScanObserved(selected);return (GameLibrary.Match(scan.Processes,selected),scan.Unavailable);
 }
 internal static (ObservedGame[] Processes,int Unavailable) ScanObserved(string[] selected){
  var scan=ScanNames(selected.Select(p=>Path.GetFileNameWithoutExtension(p)).Distinct(StringComparer.OrdinalIgnoreCase));
  return (scan.Processes.Where(p=>selected.Contains(GameLibrary.Normalize(p.Path),StringComparer.OrdinalIgnoreCase)).ToArray(),scan.Unavailable);
 }
 internal static string RunningLeaguePath()=>GameLibrary.RunningLeaguePath(ScanNames([Path.GetFileNameWithoutExtension(GameLibrary.LeagueExecutable)]).Processes);
 internal static (ObservedGame[] Processes,int Unavailable) ScanSupportedGames(){
  var scan=ScanNames(["League of Legends","VALORANT-Win64-Shipping"]);
  return (scan.Processes.Where(p=>GameLibrary.SupportedMatchPath(p.Path)).ToArray(),scan.Unavailable);
 }
 static (ObservedGame[] Processes,int Unavailable) ScanNames(IEnumerable<string> names){
  var found=new List<ObservedGame>();int unavailable=0;
  foreach(string name in names)foreach(var process in Process.GetProcessesByName(name))using(process){
   try{using var handle=OpenProcess(0x1000,false,(uint)process.Id);if(handle.IsInvalid){unavailable++;continue;}
    var path=new StringBuilder(32768);int length=path.Capacity;
    if(!QueryFullProcessImageName(handle,0,path,ref length)||!GetProcessTimes(handle,out long created,out _,out _,out _)||created<=0||!IsRunning(handle)){unavailable++;continue;}
    found.Add(new((uint)process.Id,(ulong)created,path.ToString()));
   }catch(Exception error)when(error is InvalidOperationException or System.ComponentModel.Win32Exception or IOException){unavailable++;}
  }
  return (found.DistinctBy(p=>p.Pid).ToArray(),unavailable);
 }
}
