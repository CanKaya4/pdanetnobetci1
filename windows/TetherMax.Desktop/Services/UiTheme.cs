using System.Windows;
using System.Windows.Media;
namespace TetherMax;
internal static class UiTheme {
 public static readonly SolidColorBrush Background=new(),Surface=new(),Ink=new(),Muted=new(),Accent=new(),Button=new(),Chrome=new();
 public static bool Light {get;private set;}=true;
 public static int Motion {get;set;}=1;
 public static bool GameSession {get;set;}
 public static bool Transparency {get;set;}=true;
 public static bool Animate=>!GameSession&&Motion>0&&SystemParameters.ClientAreaAnimation&&!SystemParameters.HighContrast;
 static UiTheme(){SetLight(true);}
 public static void SetLight(bool light){Light=light;
  var brushes=new[]{Background,Surface,Ink,Muted,Accent,Button,Chrome};
  var colors=light?new[]{"#F5F5F7","#FFFFFF","#1D1D1F","#62656D","#0066CC","#E8EAED","#EFF0F3"}:new[]{"#111214","#1C1D20","#F5F5F7","#A6ABB5","#79B5FF","#32353B","#25272C"};
  for(int i=0;i<brushes.Length;i++){var color=(Color)ColorConverter.ConvertFromString(colors[i]);brushes[i].BeginAnimation(SolidColorBrush.ColorProperty,null);brushes[i].Color=color;brushes[i].BeginAnimation(SolidColorBrush.ColorProperty,new System.Windows.Media.Animation.ColorAnimation(color,color,TimeSpan.Zero));}
  Surface.Opacity=1;Chrome.Opacity=Transparency&&!SystemParameters.HighContrast?0.94:1;
 }
 public static string Bytes(double bytes){string[] units={"B","KB","MB","GB","TB"};int i=0;while(bytes>=1000&&i<4){bytes/=1000;i++;}return $"{bytes:0.##} {units[i]}";}
}
