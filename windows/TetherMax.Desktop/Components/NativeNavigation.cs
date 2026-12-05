using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Input;
namespace TetherMax;

// Stable route IDs preserve tray links and connection flows. The presentation
// groups those routes into four workspaces, with preferences outside the tabs.
internal sealed class NativeNavigation {
 internal static readonly int[] PrimaryRoutes=[0,2,3,4];
 internal static readonly string[] PrimaryLabels=["Bağlantı","Performans","Cihazlar","Analiz"];
 readonly TabControl pages;
 readonly List<RadioButton> primary=[];
 readonly Panel secondary;
 readonly Button back,preferences;
 readonly TextBlock title,subtitle;
 readonly Stack<int> history=[];
 bool syncing,goingBack;
 int current;
 internal static int Group(int route)=>route switch{0 or 1=>0,2=>1,3 or 5=>2,4=>3,_=>-1};
 internal NativeNavigation(TabControl pages,Panel tabs,Panel secondary,Button back,Button preferences,TextBlock title,TextBlock subtitle){
  this.pages=pages;this.secondary=secondary;this.back=back;this.preferences=preferences;this.title=title;this.subtitle=subtitle;
  for(int i=0;i<PrimaryRoutes.Length;i++){
   int route=PrimaryRoutes[i];var item=new RadioButton{Content=PrimaryLabels[i],GroupName="Workspaces",Style=(Style)Application.Current.FindResource("WorkspaceTab"),Tag=route};
   AutomationProperties.SetName(item,PrimaryLabels[i]);item.Checked+=(_,_)=>{if(!syncing)Select(route);};tabs.Children.Add(item);primary.Add(item);
  }
  back.Click+=(_,_)=>Back();preferences.Click+=(_,_)=>Select(6);
  pages.SelectionChanged+=(_,e)=>{if(e.Source!=pages)return;if(!goingBack&&pages.SelectedIndex!=current){history.Push(current);if(history.Count>32){var recent=history.Take(16).Reverse().ToArray();history.Clear();foreach(int route in recent)history.Push(route);}}current=pages.SelectedIndex;Refresh();};
  Refresh();
 }
 internal void Select(int route)=>pages.SelectedIndex=Math.Clamp(route,0,pages.Items.Count-1);
 internal void Back(){if(history.Count==0){Select(0);return;}goingBack=true;try{Select(history.Pop());}finally{goingBack=false;}}
 internal bool HandleKey(KeyEventArgs e){
  if(Keyboard.Modifiers==ModifierKeys.Control){int index=e.Key switch{Key.D1=>0,Key.D2=>1,Key.D3=>2,Key.D4=>3,_=>-1};if(index>=0){Select(PrimaryRoutes[index]);return true;}if(e.Key==Key.OemComma){Select(6);return true;}}
  if(Keyboard.Modifiers==ModifierKeys.Alt&&e.SystemKey==Key.Left){Back();return true;}return false;
 }
 void Refresh(){
  int route=pages.SelectedIndex,group=Group(route);syncing=true;
  try{for(int i=0;i<primary.Count;i++)primary[i].IsChecked=i==group;}finally{syncing=false;}
  preferences.Foreground=route is 6 or 7?UiTheme.Accent:UiTheme.Muted;
  back.IsEnabled=history.Count>0||route!=0;back.Visibility=back.IsEnabled?Visibility.Visible:Visibility.Collapsed;
  string[] titles=["Bağlantı","Bağlantı ayrıntıları","Performans","Cihazlar","Analiz","Wi-Fi paylaşımı","Ayarlar","Tanılama"];
  string[] copy=["Mobil internetin. Kendi kontrolünde.","Bağlantı sürecini adım adım izle.","Kullanımına uygun dengeyi bul.","Telefonun ve paylaştığın bağlantılar.","Kullanımını ve bağlantının davranışını gör.","USB bağlantını diğer cihazlarla paylaş.","TetherMax'i kendine göre düzenle.","Bağlantıyı incele ve sorunları araştır."];
  title.Text=titles[route];subtitle.Text=copy[route];secondary.Children.Clear();
  (int Route,string Label)[] sections=group switch{0=>[(0,"Genel"),(1,"Ayrıntılar")],2=>[(3,"Telefon"),(5,"Wi-Fi paylaşımı")],_=>route is 6 or 7?[(6,"Genel"),(7,"Tanılama")]:[]};
  foreach(var section in sections){var item=new RadioButton{Content=section.Label,GroupName="Sections",Style=(Style)Application.Current.FindResource("SectionTab"),IsChecked=section.Route==route};int target=section.Route;item.Checked+=(_,_)=>Select(target);AutomationProperties.SetName(item,section.Label);secondary.Children.Add(item);}
  secondary.Visibility=sections.Length==0?Visibility.Collapsed:Visibility.Visible;
 }
 internal void VerifyOffline(){
  for(int i=0;i<primary.Count;i++){primary[i].IsChecked=true;if(pages.SelectedIndex!=PrimaryRoutes[i])throw new InvalidOperationException("Primary workspace did not open");}
  Select(5);if(primary[2].IsChecked!=true)throw new InvalidOperationException("Sharing must belong to Devices");
  Select(7);if(secondary.Children.Count!=2||primary.Any(p=>p.IsChecked==true))throw new InvalidOperationException("Preferences must have their own secondary navigation");
  Select(3);Select(6);Back();if(pages.SelectedIndex!=3)throw new InvalidOperationException("Back must return to the source workspace");Select(0);
 }
}
