using System.Text.Json;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Documents;
using System.Windows.Media;
namespace TetherMax;
internal sealed class MetricsDashboard : WrapPanel {
 readonly Dictionary<string,TextBlock> values=new();
 public MetricsDashboard() {
  Margin=new Thickness(0);
  SizeChanged+=(_,_)=>{int columns=ActualWidth>=640?4:2;int index=0;foreach(Border card in Children){card.Width=Math.Max(125,ActualWidth/columns-0.5);card.BorderThickness=new Thickness(0,0,++index%columns==0?0:1,0);}};
  foreach(var item in new[]{("DownloadMbps","↓  İndirme","Mbps"),("UploadMbps","↑  Yükleme","Mbps"),("QueryRTTMs","Yol gecikmesi","ms"),("JitterMs","Gecikme değişimi","ms")}) {
   var panel=new StackPanel();panel.Children.Add(new TextBlock{Text=item.Item2,Foreground=UiTheme.Muted,FontSize=12});
   var value=new TextBlock{Text="—",FontSize=32,FontWeight=FontWeights.SemiBold,Foreground=UiTheme.Ink,Margin=new Thickness(0,14,0,4)};
   Typography.SetNumeralAlignment(value,FontNumeralAlignment.Tabular);values[item.Item1]=value;panel.Children.Add(value);panel.Children.Add(new TextBlock{Text=item.Item3,Foreground=UiTheme.Muted,FontSize=11});
   Children.Add(new Border{Child=panel,Width=192,Padding=new Thickness(20,12,20,12),Margin=new Thickness(0),CornerRadius=new CornerRadius(0),Background=System.Windows.Media.Brushes.Transparent,BorderBrush=UiTheme.Button,BorderThickness=new Thickness(1)});
  }
 }
 public void Clear(){foreach(var text in values.Values)text.Text="—";}
 public void Accept(JsonElement data) {foreach(var pair in values)pair.Value.Text=data.TryGetProperty(pair.Key,out var value)&&value.ValueKind==JsonValueKind.Number&&double.IsFinite(value.GetDouble())&&value.GetDouble()>=0?value.GetDouble().ToString("0.##"):"—";}
}
