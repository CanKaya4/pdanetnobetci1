using System.Text.Json.Serialization;
namespace TetherMax;
internal sealed record TrafficSettings(
    [property:JsonPropertyName("mode")] string Mode="auto",
    [property:JsonPropertyName("uploadMbps")] double UploadMbps=0,
    [property:JsonPropertyName("downloadMbps")] double DownloadMbps=0,
    [property:JsonPropertyName("adaptive")] bool Adaptive=true,
    [property:JsonPropertyName("dnsProfile")] string DnsProfile="cloudflare",
    [property:JsonPropertyName("focus")] GameFocusSettings? Focus=null) {
    public bool Acknowledged(System.Text.Json.JsonElement data){
        if(!data.TryGetProperty("phoneSettingsConfirmed",out var ok)||ok.ValueKind!=System.Text.Json.JsonValueKind.True||!data.TryGetProperty("settings",out var settings))return false;
        try{var value=System.Text.Json.JsonSerializer.Deserialize<TrafficSettings>(settings);return value!=null&&(value with{Focus=null})==(this with{Focus=null});}catch(System.Text.Json.JsonException){return false;}
    }
}

