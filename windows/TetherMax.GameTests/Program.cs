using TetherMax;

// No native calls, public probes, adapters or physical game processes.
int passed=0;
void Check(bool result,string name){if(!result)throw new Exception(name);passed++;}
var game=new ObservedGame(42,1234,@"C:\Games\game.exe");
var bg=new ObservedGame(43,1235,@"C:\Apps\download.exe");
var normal=new ProcessTuning(0x20,0,0);
var fake=new Fake();fake.Values[game]=normal;fake.Values[bg]=normal;
TuningLease[] journal=[];
var optimizer=new GameOptimization(fake,[],saved=>journal=saved);
fake.BeforeWrite=()=>Check(journal.Length>0,"journal persisted before write");
optimizer.Update([game],[bg]);
Check(fake.Values[game]==new ProcessTuning(0x8000,1,0),"game AboveNormal + HighQoS");
Check(fake.Values[bg]==new ProcessTuning(0x4000,1,1),"selected background BelowNormal + EcoQoS");
int writes=fake.Writes;optimizer.Update([game],[bg]);Check(fake.Writes==writes,"stable session does not rewrite process settings");
optimizer.Update([],[]);Check(fake.Values[game]==normal&&fake.Values[bg]==normal&&journal.Length==0,"disable/last game exit restores everything");
optimizer.Update([game],[bg]);
var recovered=new GameOptimization(fake,journal,saved=>journal=saved);recovered.RestoreAll();
Check(fake.Values[game]==normal&&fake.Values[bg]==normal&&journal.Length==0,"restart recovery");
fake.BeforeWrite=null;optimizer=new GameOptimization(fake,[],saved=>journal=saved);
optimizer.Update([game],[]);fake.Values.Remove(game);var reused=game with{Started=9999};fake.Values[reused]=normal;
optimizer.RestoreAll();Check(fake.Values[reused]==normal&&optimizer.Pending==0,"recycled PID untouched");
fake.Values[game]=normal;optimizer.Update([game],[]);fake.Values[game]=fake.Values[game] with{Priority=0x80};optimizer.RestoreAll();
Check(fake.Values[game]==normal with{Priority=0x80},"independent priority change preserved");
fake.Values[game]=normal;fake.FailAfterPriority=true;optimizer.Update([game],[]);
Check(optimizer.Pending==1&&fake.Values[game].Priority==0x8000,"partial mutation retains recovery record");
fake.FailAfterPriority=false;optimizer.RestoreAll();Check(fake.Values[game]==normal,"partial mutation restored");
var denied=new GameOptimization(fake,[],_=>throw new IOException("disk full"));writes=fake.Writes;
denied.Update([game],[]);Check(fake.Writes==writes&&denied.Pending==0,"journal failure prevents mutation");
optimizer.Update([game],[]);fake.Deny=true;optimizer.RestoreAll();Check(optimizer.Pending==1,"access denied recovery stays pending");
fake.Deny=false;optimizer.RestoreAll();Check(optimizer.Pending==0,"recovery retries after access returns");
Check(GameOptimization.Target(new(0x80,2,2),true)==new ProcessTuning(0x80,3,2),"existing High class and unrelated power bits preserved");
Check(GameOptimization.Target(new(0x40,0,0),false).Priority==0x40,"Idle background priority is not raised");
bool invalidJournal=false;try{new GameOptimization(fake,[null!],_=>{});}catch(IOException){invalidJournal=true;}Check(invalidJournal,"malformed recovery journal fails closed");
Check(!GameLibrary.BackgroundAllowed(@"C:\Tools\PdaNetPC.exe")&&!GameLibrary.BackgroundAllowed(@"C:\Tools\Discord.exe")&&!GameLibrary.BackgroundAllowed(@"C:\Tools\vgc.exe"),"connectivity voice anti-cheat exclusions");
Check(GameLibrary.Match([game],[@"C:\Other\game.exe"]).Length==0,"same name different path does not match");
Check(GameLibrary.Match([game],[game.Path.ToUpperInvariant()]).Length==1,"full path comparison case insensitive");
var league=new ObservedGame(44,1236,@"C:\Riot Games\League of Legends\Game\League of Legends.exe");
var launcher=new ObservedGame(45,1237,@"C:\Riot Games\League of Legends\LeagueClient.exe");
var saved=new GameLibrary(true,[launcher.Path,@"C:\Riot Games\League of Legends\LeagueClientUx.exe",@"C:\Riot Games\League of Legends\LeagueClientUxRender.exe",game.Path]);
var targets=saved.MatchExecutablePaths();
Check(new GameLibrary(true,[]).AutoDetect,"automatic supported-game discovery is enabled without a manual list");
Check(System.Text.Json.JsonSerializer.Deserialize<GameLibrary>("{\"Enabled\":true,\"Paths\":[]}")?.AutoDetect==true,"existing saved empty libraries receive automatic discovery without rewriting preferences");
Check(new GameLibrary(true,[]).BackgroundMbps==0&&new GameFocusSettings(true,[]).BackgroundMbps==0,"default focus has no fixed background ceiling");
Check(System.Text.Json.JsonSerializer.Deserialize<GameLibrary>("{\"Enabled\":true,\"Paths\":[]}")?.BackgroundMbps==0,"older documents without a budget keep no fixed background ceiling");
Check(new GameFocusSettings(true,[],2,8,50)!=new GameFocusSettings(true,[],2),"explicit gaming aggregate ceiling changes the policy lease");
var calibrated=System.Text.Json.JsonSerializer.Deserialize<GameFocusSettings>(System.Text.Json.JsonSerializer.Serialize(new GameFocusSettings(true,[],2,8,50)));
Check(calibrated?.GameUploadMbps==8&&calibrated.GameDownloadMbps==50,"explicit gaming aggregate ceilings survive control serialization");
Check(GameLibrary.SupportedMatchPath(league.Path)&&GameLibrary.SupportedMatchPath(@"D:\Riot Games\VALORANT\live\ShooterGame\Binaries\Win64\VALORANT-Win64-Shipping.exe"),"real Riot match path shapes are recognized");
Check(!GameLibrary.SupportedMatchPath(launcher.Path)&&!GameLibrary.SupportedMatchPath(@"C:\Tools\FakeGame\League of Legends.exe")&&!GameLibrary.SupportedMatchPath(@"C:\Tools\VALORANT-Win64-Shipping.exe"),"launchers and misleading executable locations are not auto-prioritized");
Check(new GameLibrary(true,[@"D:\Riot Games\VALORANT\live\VALORANT.exe"]).MatchExecutablePaths().Single()==@"D:\Riot Games\VALORANT\live\ShooterGame\Binaries\Win64\VALORANT-Win64-Shipping.exe","Valorant launcher resolves the same-install shipping executable");
Check(saved.Paths.Length==4&&targets.SequenceEqual([league.Path,game.Path]),"saved Riot launchers point to the same-install match without changing preferences");
Check(GameLibrary.Match([launcher,league,league with{Pid=49,Path=@"C:\Other\Game\League of Legends.exe"}],targets).SequenceEqual([new FocusProcess(league.Pid,league.Started)]),"lobby and unrelated copies cannot claim match ownership");
Check(GameLibrary.RunningLeaguePath([launcher,league,league with{Pid=46,Path=league.Path.ToUpperInvariant()}])==league.Path,"running LoL selects its full match executable path only");
Check(!GameLibrary.BackgroundAllowed(league.Path),"LoL is protected from background Windows process tuning");
foreach(ObservedGame[] candidates in new ObservedGame[][]{[launcher],[league with{Started=0}],[league,league with{Path=@"C:\Other\League of Legends.exe"}]}){
 bool rejected=false;try{GameLibrary.RunningLeaguePath(candidates);}catch(IOException){rejected=true;}Check(rejected,"running LoL requires a unique valid executable path");
}
foreach(double valid in new[]{0,.125,11,10000}){new GameFocusSettings(true,[],valid).Validate();Check(true,"finite zero or explicit background ceiling accepted");}
foreach(double bad in new[]{double.NaN,double.PositiveInfinity,-1,10001}){bool rejected=false;try{new GameFocusSettings(true,[],bad).Validate();}catch(IOException){rejected=true;}Check(rejected,"invalid traffic budget rejected");}
string originalLibraryPath=GameLibrary.FilePath;
string isolatedFolder=Path.Combine(Path.GetTempPath(),"TetherMax-GameTests-"+Guid.NewGuid().ToString("N"));
string isolatedPath=Path.Combine(isolatedFolder,"game-focus.json");
try{
 GameLibrary.FilePath=isolatedPath;
 foreach(double budget in new[]{0,.125,100}){
  new GameLibrary(true,[],BackgroundMbps:budget,GameUploadMbps:8,GameDownloadMbps:50).Save();
  var restored=GameLibrary.Read();
  Check(restored.BackgroundMbps==budget&&restored.GameUploadMbps==8&&restored.GameDownloadMbps==50,"read preserves zero and explicit ceilings without hidden .25/10 clamp");
 }
}finally{
 GameLibrary.FilePath=originalLibraryPath;
 foreach(string path in new[]{isolatedPath,isolatedPath+".previous"})if(File.Exists(path))File.Delete(path);
 if(Directory.Exists(isolatedFolder))Directory.Delete(isolatedFolder);
}
Console.WriteLine($"PASS: {passed} isolated game optimization assertions; no Windows state changed.");

sealed class Fake:IGameTuning {
 public Dictionary<ObservedGame,ProcessTuning> Values=new();public Action? BeforeWrite;public int Writes;public bool FailAfterPriority,Deny;
 public ProcessTuning? Read(ObservedGame game){if(Deny)throw new UnauthorizedAccessException();return Values.GetValueOrDefault(game);}
 public void Write(ObservedGame game,ProcessTuning value){BeforeWrite?.Invoke();Writes++;if(FailAfterPriority){Values[game]=Values[game] with{Priority=value.Priority};throw new IOException("power write failed");}Values[game]=value;}
}
namespace TetherMax { internal static class Diagnostics {public static void Record(string operation,Exception error){} } }
