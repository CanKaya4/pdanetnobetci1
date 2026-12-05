using System.IO;
using System.Diagnostics;
using System.Reflection;
using System.Runtime.InteropServices;
using System.Windows;
using System.Windows.Media;
using System.Windows.Media.Imaging;
namespace TetherMax;
internal sealed class App : Application {
 [DllImport("user32.dll")]static extern bool SetForegroundWindow(IntPtr window);
 [DllImport("user32.dll")]static extern bool ShowWindowAsync(IntPtr window,int command);
 static bool RaiseSameVersion(){using var self=Process.GetCurrentProcess();string? version=typeof(App).Assembly.GetCustomAttribute<AssemblyInformationalVersionAttribute>()?.InformationalVersion.Split('+')[0];foreach(var process in Process.GetProcessesByName("TetherMax")){using(process){try{if(process.Id==self.Id||process.SessionId!=self.SessionId||process.MainWindowHandle==IntPtr.Zero||process.MainModule?.FileVersionInfo.ProductVersion?.Split('+')[0]!=version)continue;ShowWindowAsync(process.MainWindowHandle,9);SetForegroundWindow(process.MainWindowHandle);return true;}catch(System.ComponentModel.Win32Exception){}catch(InvalidOperationException){}}}return false;}

 [STAThread] public static void Main(string[] args) {
  bool selfTest=args.Contains("--ui-self-test");bool preview=selfTest||args.Length>=2&&args[0]=="--render-preview";
  if(preview)Diagnostics.OutputDirectory=Path.Combine(Path.GetTempPath(),"TetherMax-validation","ui-"+Guid.NewGuid().ToString("N"));
  using var single=new Mutex(false,@"Local\TetherMax.Desktop.rc3");bool owns=false;
  using var activation=new EventWaitHandle(false,EventResetMode.AutoReset,@"Local\TetherMax.Desktop.rc3.Activate");
  if(!preview){if(RaiseSameVersion())return;try{owns=single.WaitOne(0);}catch(AbandonedMutexException){owns=true;}if(!owns){activation.Set();return;}}
  ButtonMotion.Register();var app=new App();
  app.DispatcherUnhandledException+=(_,e)=>Diagnostics.Record("ui-unhandled",e.Exception);
  AppDomain.CurrentDomain.UnhandledException+=(_,e)=>{if(e.ExceptionObject is Exception error)Diagnostics.Record("process-unhandled",error);};
  TaskScheduler.UnobservedTaskException+=(_,e)=>{Diagnostics.Record("task-unobserved",e.Exception);e.SetObserved();};
  app.Resources.MergedDictionaries.Add(new ResourceDictionary { Source=new Uri("Themes/Dark.xaml",UriKind.Relative) });
  foreach(var item in new[]{("BackgroundBrush",UiTheme.Background),("InkBrush",UiTheme.Ink),("ButtonBrush",UiTheme.Button),("SurfaceBrush",UiTheme.Surface),("AccentBrush",UiTheme.Accent),("MutedBrush",UiTheme.Muted),("ChromeBrush",UiTheme.Chrome)})app.Resources[item.Item1]=item.Item2;
  if(selfTest){new Dashboard(true,false,true).RunOfflineUiChecks();Console.WriteLine("PASS 100 automatic connection requests never launch elevation or workers; X hides without cleanup; cancel keeps running; confirmed exit completes cleanup; same window reopens; four workspaces, grouped routes, source-aware back; all pages; light/dark switching; 760/1120/1440 layouts; byte units. Offline only.");app.Shutdown();return;}
  if(args.Length>=2&&args[0]=="--render-preview") {
   UiTheme.SetLight(args.Contains("light"));Window window=args.Contains("game")?new Window{Content=new System.Windows.Controls.ScrollViewer{Content=new GameFocusPanel(true),VerticalScrollBarVisibility=System.Windows.Controls.ScrollBarVisibility.Auto},Background=UiTheme.Background}:args.Contains("hotspot")?new Window{Content=new System.Windows.Controls.ScrollViewer{Content=new SharingPanel(()=>null),VerticalScrollBarVisibility=System.Windows.Controls.ScrollBarVisibility.Auto},Background=UiTheme.Background}:new Dashboard(true);
   if(window is Dashboard previewWindow&&args.Contains("games"))previewWindow.SelectPreviewPage(2);
   if(window is Dashboard analysisPreview&&args.Contains("analysis"))analysisPreview.SelectPreviewPage(4);
   if(window is Dashboard routedPreview){foreach(var route in new[]{("overview",0),("connection",1),("performance",2),("devices",3),("analysis",4),("sharing",5),("preferences",6),("diagnostics",7)})if(args.Contains(route.Item1))routedPreview.SelectPreviewPage(route.Item2);}
   int width=args.Contains("wide")?1440:args.Contains("compact")?760:1120;int height=args.Contains("short")?650:850;var visual=(FrameworkElement)window.Content;visual.Measure(new Size(width,height));visual.Arrange(new Rect(0,0,width,height));visual.UpdateLayout();
   var image=new RenderTargetBitmap(width,height,96,96,PixelFormats.Pbgra32);image.Render(visual);
   var encoder=new PngBitmapEncoder();encoder.Frames.Add(BitmapFrame.Create(image));using(var file=File.Create(args[1]))encoder.Save(file);window.Close();app.Shutdown();return;
  }
  var dashboard=new Dashboard(false,args.Contains("--manual-start"),connectOnce:args.Contains("--connect-once"));
  var wake=ThreadPool.RegisterWaitForSingleObject(activation,(_,_)=>{if(!app.Dispatcher.HasShutdownStarted)app.Dispatcher.BeginInvoke(()=>dashboard.ActivateExisting());},null,Timeout.Infinite,false);
  try{app.Run(dashboard);}finally{wake.Unregister(null);if(owns)single.ReleaseMutex();}
 }
}
