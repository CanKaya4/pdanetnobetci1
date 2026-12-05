using System.Diagnostics;
using System.IO;
using System.Text.Json;
using System.Windows;
using System.Windows.Controls;
namespace TetherMax;

internal sealed class GameFocusPanel:Border {
 readonly ListBox games=new(){MinHeight=75,MaxHeight=190,Margin=new Thickness(0,12,0,12)};
 readonly TextBlock status=new(){TextWrapping=TextWrapping.Wrap,Foreground=UiTheme.Accent,Margin=new Thickness(0,10,0,0)};
 readonly TextBlock counters=new(){TextWrapping=TextWrapping.Wrap,Foreground=UiTheme.Muted};
 readonly TextBlock windowsStatus=new(){TextWrapping=TextWrapping.Wrap,Foreground=UiTheme.Accent,Margin=new Thickness(0,8,0,8)};
 readonly ListBox backgroundApps=new(){MinHeight=45,MaxHeight=120,Margin=new Thickness(0,8,0,8)};
 public GameLibrary Library{get;private set;}
 public bool Detected{get;private set;}
 public event Action? EnableProtectionRequested;
 public event Action? ReturnToAutomaticRequested;
 public event Action? DisableProtectionRequested;
 public GameFocusPanel(bool preview=false){
  try{Library=preview?new(true,[]):GameLibrary.Read();}catch(Exception error){Diagnostics.Record("game-library-read",error);Library=new(false,[]);}
  Background=UiTheme.Surface;CornerRadius=new CornerRadius(20);Padding=new Thickness(20);Margin=new Thickness(0,0,0,20);
  foreach(var list in new[]{games,backgroundApps}){list.Background=UiTheme.Background;list.Foreground=UiTheme.Ink;list.BorderBrush=UiTheme.Muted;list.BorderThickness=new Thickness(.5);}
  var body=new StackPanel();Child=body;
  body.Children.Add(new TextBlock{Text="Oyun modu",Foreground=UiTheme.Ink,FontWeight=FontWeights.SemiBold,FontSize=23});
  body.Children.Add(new TextBlock{Text="LoL ve Valorant maçlarını otomatik korur. Diğer oyunları aşağıdan ekleyebilirsin.",Foreground=UiTheme.Muted,TextWrapping=TextWrapping.Wrap,Margin=new Thickness(0,10,0,12)});
  var enabled=new CheckBox{Content="Seçtiğim oyunlarda otomatik etkinleştir",IsChecked=Library.Enabled};body.Children.Add(enabled);
  enabled.Click+=(_,_)=>{Library=Library with{Enabled=enabled.IsChecked==true};Save();};
  var autoDetect=new CheckBox{Content="LoL ve Valorant maçlarını otomatik tanı",IsChecked=Library.AutoDetect,Margin=new Thickness(0,8,0,8)};body.Children.Add(autoDetect);
  autoDetect.Click+=(_,_)=>{Library=Library with{AutoDetect=autoDetect.IsChecked==true};Save();};
  body.Children.Add(games);RefreshList();
  var actions=new WrapPanel();body.Children.Add(actions);
  void Action(string label,Action action,WrapPanel? host=null){var button=new Button{Content=label,Padding=new Thickness(14,9,14,9),Margin=new Thickness(0,0,10,8)};button.Click+=(_,_)=>{try{action();}catch(Exception error){status.Text=error.Message;Diagnostics.Record("game-library-action",error);}};(host??actions).Children.Add(button);}
  Action("Ping korumasını elle aç",()=>EnableProtectionRequested?.Invoke());
  Action("Otomatiğe dön",()=>ReturnToAutomaticRequested?.Invoke());
  Action("Ping korumasını kapat",()=>DisableProtectionRequested?.Invoke());
  var rates=new WrapPanel{Margin=new Thickness(0,8,0,8)};body.Children.Add(rates);
  var gameUp=new TextBox{Text=Library.GameUploadMbps.ToString(System.Globalization.CultureInfo.CurrentCulture),Width=70,Margin=new Thickness(0,0,14,0)};
  var gameDown=new TextBox{Text=Library.GameDownloadMbps.ToString(System.Globalization.CultureInfo.CurrentCulture),Width=70,Margin=new Thickness(0,0,14,0)};
  rates.Children.Add(new TextBlock{Text="Oyun sırasında bağlantının yükleme / indirme tavanı · Mbps",TextWrapping=TextWrapping.Wrap,MaxWidth=320,Foreground=UiTheme.Muted,VerticalAlignment=VerticalAlignment.Center,Margin=new Thickness(0,0,14,0)});rates.Children.Add(gameUp);rates.Children.Add(gameDown);
  Action("Tavanları kaydet",()=>{
   bool Parse(string text,out double v)=>double.TryParse(text,System.Globalization.NumberStyles.Float,System.Globalization.CultureInfo.CurrentCulture,out v)||double.TryParse(text,System.Globalization.NumberStyles.Float,System.Globalization.CultureInfo.InvariantCulture,out v);
   if(!Parse(gameUp.Text,out double up)||!Parse(gameDown.Text,out double down)||new[]{up,down}.Any(v=>!double.IsFinite(v)||v<0||v>10000))throw new IOException("Oyun sırasındaki bağlantı tavanları 0–10000 Mbps arasında olmalı.");
   Library=Library with{GameUploadMbps=up,GameDownloadMbps=down};Save();
  },rates);
  body.Children.Add(new TextBlock{Text="Otomatik: gerçek maç başlayınca korur, maç bitince normal trafik düzenine döner. Elle aç: korumayı hemen uygular. Bu tavanlar oyun sırasında paylaşılan bağlantının tamamına uygulanır. 0 = ek sabit tavan yok; öncelik ve ölçüme göre gecikme koruması sürer.",Foreground=UiTheme.Muted,TextWrapping=TextWrapping.Wrap,Margin=new Thickness(0,8,0,8)});
  Action("Çalışan LoL’ü ekle",()=>{Library=Library.Add(GameProcessReader.RunningLeaguePath());Save();});
  Action("Oyun .exe dosyası ekle",()=>{var picker=new Microsoft.Win32.OpenFileDialog{Filter="Oyun uygulaması (*.exe)|*.exe",CheckFileExists=true,Multiselect=false,Title="Oyunun gerçek çalışan .exe dosyasını seç"};if(picker.ShowDialog()==true){Library=Library.Add(picker.FileName);Save();}});
  Action("Seçileni kaldır",()=>{if(games.SelectedItem is string path){Library=Library with{Paths=Library.Paths.Where(p=>p!=path).ToArray()};Save();}});
  Action("Windows Oyun Modu",()=>Process.Start(new ProcessStartInfo("ms-settings:gaming-gamemode"){UseShellExecute=true}));
  Action("Grafik / GPU tercihleri",()=>Process.Start(new ProcessStartInfo("ms-settings:display-advancedgraphics"){UseShellExecute=true}));
  Action("Arka plan oyun kaydı",()=>Process.Start(new ProcessStartInfo("ms-settings:gaming-gamedvr"){UseShellExecute=true}));
  body.Children.Add(new TextBlock{Text="Oyunun gerçek çalışan dosyasını seçin. LoL başlatıcısı zaten listede ise aynı kurulumdaki maç dosyası kullanılır. Aynı isimli başka klasördeki program oyun sayılmaz.",TextWrapping=TextWrapping.Wrap,Foreground=UiTheme.Muted,Margin=new Thickness(0,8,0,8)});
  var tune=new CheckBox{Content="Windows süreç optimizasyonu · oyun açıkken otomatik",IsChecked=Library.WindowsTuning,Margin=new Thickness(0,12,0,8)};
  body.Children.Add(tune);tune.Click+=(_,_)=>{Library=Library with{WindowsTuning=tune.IsChecked==true};Save();};
  body.Children.Add(new TextBlock{Text="Oyun: normal üstü CPU önceliği ve güç kısıtlamasından çıkış. Aşağıda seçtiğin uygulamalar: düşük CPU önceliği ve EcoQoS. İşlem kapatılmaz. Oyun bitince veya seçenek kapatılınca eski ayarlar geri alınır. Erişim engellenirse atlanır; anti-cheat'e müdahale edilmez.",TextWrapping=TextWrapping.Wrap,Foreground=UiTheme.Muted});
  body.Children.Add(backgroundApps);
  var bgActions=new WrapPanel();body.Children.Add(bgActions);
  Action("Arka plan .exe ekle",()=>{var picker=new Microsoft.Win32.OpenFileDialog{Filter="Arka plan uygulaması (*.exe)|*.exe",CheckFileExists=true,Title="Oyun sırasında kaynak önceliği azaltılacak uygulama"};if(picker.ShowDialog()==true){Library=Library.AddBackground(picker.FileName);Save();}},bgActions);
  Action("Arka plan seçimini kaldır",()=>{if(backgroundApps.SelectedItem is string path){Library=Library with{BackgroundPaths=(Library.BackgroundPaths??[]).Where(p=>p!=path).ToArray()};Save();}},bgActions);
  var budgetLabel=new TextBlock{Foreground=UiTheme.Muted,Margin=new Thickness(0,10,0,4)};body.Children.Add(budgetLabel);
  var budget=new Slider{Minimum=0,Maximum=Math.Max(10,Library.BackgroundMbps),Value=Library.BackgroundMbps,TickFrequency=.25,IsSnapToTickEnabled=true,Width=250,HorizontalAlignment=HorizontalAlignment.Left};body.Children.Add(budget);
  void BudgetLabel()=>budgetLabel.Text=budget.Value==0?"Arka plan: ek sabit tavan yok · öncelik ve ölçüme göre yönetim korunur":$"Büyük arka plan aktarımlarının ortak sabit tavanı: {budget.Value:0.##} Mbps / yön";
  BudgetLabel();budget.ValueChanged+=(_,_)=>{Library=Library with{BackgroundMbps=budget.Value};BudgetLabel();Save();};
  Action("Sabit oyun / arka plan tavanlarını kaldır",()=>{
   Library=Library with{GameUploadMbps=0,GameDownloadMbps=0,BackgroundMbps=0};gameUp.Text=gameDown.Text="0";
   if(budget.Value==0){BudgetLabel();Save();}else budget.Value=0;
  });
  body.Children.Add(new TextBlock{Text="Oyun odağı Otomatik ve Oyun profillerinde, TetherMax IP motorundan geçen ve sahibi doğrulanabilen akışlarda çalışır. Arka plan için 0 seçildiğinde ek sabit bütçe uygulanmaz; trafik önceliği ve ölçüme göre genel hız yönetimi korunur. Pozitif bir tavan seçerseniz ölçülen genel hızın yaklaşık %15'i daha düşükse o bütçe kullanılır (en az 0,128 Mbps). DNS ve küçük paketler korunur.",TextWrapping=TextWrapping.Wrap,Foreground=UiTheme.Muted,Margin=new Thickness(0,8,0,8)});
  body.Children.Add(new TextBlock{Text="LoL: League of Legends.exe · VALORANT: VALORANT-Win64-Shipping.exe · Rust: RustClient.exe · Deadlock: gerçek çalışan oyun .exe'si. Oyun içi Reflex destekleniyorsa aç; FPS tavanını yoğun sahnelerde sürdürebildiğin değere göre ölç. Sürücü, sıcaklık, sunucu ve hücresel sinyal kaynaklı sıçramalar ayrıca incelenmelidir.",TextWrapping=TextWrapping.Wrap,Foreground=UiTheme.Muted});
  body.Children.Add(windowsStatus);
  body.Children.Add(status);body.Children.Add(counters);
  var help=new StackPanel();foreach(var block in body.Children.OfType<TextBlock>().Where(t=>t.Text.Length>100).ToArray()){body.Children.Remove(block);help.Children.Add(block);}
  body.Children.Add(new Expander{Header="Nasıl çalışır?",Content=help,Margin=new Thickness(0,16,0,0),Foreground=UiTheme.Muted});LocalScan([],0);
 }
 void RefreshList(){games.ItemsSource=Library.Paths;backgroundApps.ItemsSource=Library.BackgroundPaths??[];}
 public void WindowsStatus(string message)=>windowsStatus.Text=message;
 void Save(){Library.Save();RefreshList();LocalScan([],0);}
 public void LocalScan(FocusProcess[] processes,int unavailable){Detected=Library.Enabled&&processes.Length>0;status.Text=!Library.Enabled?"Oyun odağı kapalı":Detected?$"{processes.Length} oyun işlemi doğrulandı · aktarım motorunun onayı bekleniyor":unavailable>0?"Süreç bilgisine erişilemedi; öncelik uygulandığı varsayılmadı":Library.AutoDetect?"LoL / Valorant maçı bekleniyor · otomatik koruma hazır":Library.Paths.Length==0?"Önce bir oyun .exe dosyası ekleyin":"Oyun bekleniyor · normal trafik düzeni";}
 public void Accept(JsonElement data){
  string requested=data.TryGetProperty("requested",out var request)?request.GetString()??"auto":"auto";
  if(requested=="maximum"){status.Text="Ping koruması kapalı · serbest hız";return;}
  if(requested=="gaming"&&!Detected){status.Text="Ping koruması elle açık · seçili trafik ayarları uygulanıyor";return;}
  if(!Library.Enabled||!Detected)return;
  bool active=data.TryGetProperty("gameFocusActive",out var value)&&value.ValueKind==JsonValueKind.True;
  bool otherMode=data.TryGetProperty("active",out var mode)&&mode.GetString() is string profile&&profile!="gaming";
  status.Text=active?"Oyun odağı etkin · doğrulanmış süreç akışları öncelikli":otherMode?"Oyun algılandı · bu profilde oyun odağı uygulanmıyor":"Oyun algılandı · akış sahipliği / IP motoru onayı bekleniyor";
  if(data.TryGetProperty("GamePackets",out var game)&&game.TryGetUInt64(out ulong g)&&data.TryGetProperty("BackgroundPackets",out var background)&&background.TryGetUInt64(out ulong b))counters.Text=$"Oturumda öncelikli oyun paketi: {g:N0} · bütçeden geçen arka plan paketi: {b:N0}";
 }
 public void DeliveryFailed(){status.Text="Oyun algılandı; politika motoruna iletilemedi. Genel bağlantı korunuyor.";}
}
