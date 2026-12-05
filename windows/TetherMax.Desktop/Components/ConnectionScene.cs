using System.Globalization;
using System.Windows;
using System.Windows.Media;
namespace TetherMax;

// Native vectors, redrawn only on state changes. No animation timer or network IO.
internal sealed class ConnectionScene : FrameworkElement {
    string mood="idle";
    public string Mood { get=>mood; set { if(mood==value)return;mood=value;InvalidateVisual(); } }
    public ConnectionScene(){Height=216;IsHitTestVisible=false;System.Windows.Automation.AutomationProperties.SetName(this,"Telefon ve bilgisayar arasında USB bağlantısı");}
    protected override void OnRender(DrawingContext d){
        base.OnRender(d);if(ActualWidth<=0||ActualHeight<=0)return;
        double scale=Math.Min(ActualWidth/320,ActualHeight/216);
        d.PushTransform(new TranslateTransform((ActualWidth-320*scale)/2,(ActualHeight-216*scale)/2));d.PushTransform(new ScaleTransform(scale,scale));
        bool active=mood=="connected";var line=new Pen(UiTheme.Button,1);
        var haze=new SolidColorBrush(UiTheme.Light?Color.FromRgb(242,246,252):Color.FromRgb(25,34,47));
        d.DrawEllipse(haze,null,new Point(160,108),104,104);
        d.DrawEllipse(null,line,new Point(160,108),82,82);d.DrawEllipse(null,line,new Point(160,108),103,103);
        var cable=new Pen(active?UiTheme.Accent:UiTheme.Muted,2){DashStyle=new DashStyle(new double[]{2,4},0)};
        d.DrawLine(cable,new Point(119,110),new Point(201,110));
        d.DrawRoundedRectangle(UiTheme.Surface,new Pen(UiTheme.Ink,1.8),new Rect(64,55,62,114),13,13);
        d.DrawRoundedRectangle(haze,null,new Rect(70,62,50,99),8,8);
        d.DrawRoundedRectangle(UiTheme.Ink,null,new Rect(85,65,20,4),2,2);
        d.DrawLine(new Pen(UiTheme.Muted,2),new Point(87,153),new Point(103,153));
        d.DrawRoundedRectangle(UiTheme.Surface,new Pen(UiTheme.Ink,1.8),new Rect(193,68,88,67),9,9);
        d.DrawRoundedRectangle(haze,null,new Rect(200,75,74,52),4,4);
        d.DrawLine(new Pen(UiTheme.Ink,1.8),new Point(237,136),new Point(237,150));
        d.DrawLine(new Pen(UiTheme.Ink,1.8),new Point(219,151),new Point(255,151));
        d.DrawEllipse(UiTheme.Surface,new Pen(UiTheme.Button,1),new Point(160,110),19,19);
        var symbol=new Pen(active?UiTheme.Accent:UiTheme.Muted,1.8){StartLineCap=PenLineCap.Round,EndLineCap=PenLineCap.Round};
        d.DrawLine(symbol,new Point(160,100),new Point(160,120));d.DrawLine(symbol,new Point(155,105),new Point(160,100));d.DrawLine(symbol,new Point(165,105),new Point(160,100));d.DrawLine(symbol,new Point(160,113),new Point(166,109));
        d.DrawText(new FormattedText("USB",CultureInfo.CurrentCulture,FlowDirection.LeftToRight,new Typeface("Segoe UI"),10,UiTheme.Muted,VisualTreeHelper.GetDpi(this).PixelsPerDip),new Point(151,180));
        d.Pop();d.Pop();
    }
}
