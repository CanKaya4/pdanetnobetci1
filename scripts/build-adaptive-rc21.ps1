$ErrorActionPreference='Stop'
$taskRoot=Split-Path $PSScriptRoot -Parent
$taskPublish=Join-Path $taskRoot 'build/adaptive-rc21-publish'
Push-Location $taskRoot
try {
 function Check {if($LASTEXITCODE){throw "RC21 build failed: $LASTEXITCODE"}}
 New-Item -ItemType Directory -Force $taskPublish,'build/artifacts','build/reports' | Out-Null
 & scripts/build-mobile.ps1 -Name 'TetherMax-Android-RC21.apk';Check
 dotnet publish windows/TetherMax.Desktop -c Release -r win-x64 --self-contained true -o $taskPublish;Check
 dotnet publish windows/TetherMax.Network -c Release -r win-x64 --self-contained true -o $taskPublish;Check
 $env:GOROOT=(Resolve-Path ../.tools/go).Path
 $env:GOTOOLCHAIN='go1.26.3'
 $env:GOCACHE=Join-Path $taskRoot '.ci-tools/go-cache'
 & "$env:GOROOT/bin/go.exe" -C host build -trimpath -o (Join-Path $taskPublish 'tethermax-engine.exe') ./cmd/tethermax;Check
 $taskWintun=Join-Path $taskRoot '.ci-tools/wintun-0.14.1/wintun/bin/amd64/wintun.dll'
 if((Get-FileHash -LiteralPath $taskWintun).Hash -ne 'E5DA8447DC2C320EDC0FC52FA01885C103DE8C118481F683643CACC3220DAFCE' -or (Get-AuthenticodeSignature -LiteralPath $taskWintun).Status -ne 'Valid'){throw 'Official Wintun integrity check failed'}
 Copy-Item -LiteralPath $taskWintun -Destination (Join-Path $taskPublish 'wintun.dll') -Force
 Copy-Item -LiteralPath '.ci-tools/wintun-0.14.1/wintun/LICENSE.txt' -Destination (Join-Path $taskPublish 'WINTUN-LICENSE.txt') -Force
 Copy-Item -LiteralPath 'THIRD_PARTY_NOTICES.md' -Destination $taskPublish -Force
 $taskToolsZip=Join-Path $taskRoot 'build/platform-tools-r37.0.1-win.zip'
 if(!(Test-Path -LiteralPath $taskToolsZip)){Invoke-WebRequest -Uri 'https://dl.google.com/android/repository/platform-tools_r37.0.1-win.zip' -OutFile $taskToolsZip}
 if((Get-FileHash -LiteralPath $taskToolsZip).Hash -ne '45F4D63113E895EBDE0C90F194099A4676B6AC653BD28D54314A9E022BBC1A99'){throw 'Google platform-tools checksum mismatch'}
 Expand-Archive -LiteralPath $taskToolsZip -DestinationPath 'build/rc21-adb-tools' -Force
 $taskAdbTarget=Join-Path $taskPublish 'platform-tools'
 New-Item -ItemType Directory -Force -Path $taskAdbTarget | Out-Null
 foreach($taskName in @('adb.exe','AdbWinApi.dll','AdbWinUsbApi.dll','libwinpthread-1.dll','NOTICE.txt','source.properties')){
  Copy-Item -LiteralPath (Join-Path 'build/rc21-adb-tools/platform-tools' $taskName) -Destination (Join-Path $taskAdbTarget $taskName) -Force
 }
 $taskPython='C:/Program Files/WindowsApps/OpenAI.CodexPrimaryRuntime.v26-1204-27-0_26.1204.27.0_x64__3k8sg7r9htsxt/dependencies/python/python.exe'
 & $taskPython scripts/package-windows.py --publish-dir $taskPublish --version 1.0.21 --output build/artifacts/TetherMax-Windows-x64-RC21.msi;Check
 & scripts/inspect-smart-package.ps1 -Path 'build/artifacts/TetherMax-Windows-x64-RC21.msi' -Version '1.0.21' -Report 'build/reports/adaptive-rc21-msi-inspection.json';Check
 $taskFiles=@(Get-ChildItem -LiteralPath $taskPublish -File -Recurse | ForEach-Object {[pscustomobject]@{path=[IO.Path]::GetRelativePath($taskPublish,$_.FullName);sha256=(Get-FileHash -LiteralPath $_.FullName).Hash.ToLowerInvariant();bytes=$_.Length}})
 [pscustomobject]@{version='1.0.0-rc.21';files=$taskFiles}|ConvertTo-Json -Depth 5|Set-Content -LiteralPath 'build/reports/adaptive-rc21-package.json' -Encoding UTF8
 Get-FileHash -LiteralPath 'build/artifacts/TetherMax-Windows-x64-RC21.msi','build/artifacts/TetherMax-Android-RC21.apk'
}finally{Pop-Location}
