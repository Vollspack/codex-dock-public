param([string]$Distribution = 'Ubuntu', [Parameter(Mandatory=$true)][string]$LinuxUser, [Parameter(Mandatory=$true)][string]$CodexPath, [string]$TestThread = '', [switch]$ObserveOnly)
$ErrorActionPreference = 'Stop'
# Diagnostic only: existing daemon required. Never print conversation bodies or credentials.
Add-Type -TypeDefinition @'
using System;
using System.IO;
using System.Diagnostics;
using System.Text;
using System.Security.Cryptography;
public class DockProbe : IDisposable {
  Process p; Stream input, output;
  public DockProbe(string distro, string user, string path) {
    foreach (var s in new[]{distro,user,path}) if(s.Contains("\"") || s.Contains("\n") || s.Contains(" ")) throw new Exception("Invalid argument");
    p = new Process(); p.StartInfo = new ProcessStartInfo("wsl.exe", "-d "+distro+" -u "+user+" --exec "+path+" app-server proxy");
    p.StartInfo.UseShellExecute=false; p.StartInfo.RedirectStandardInput=true; p.StartInfo.RedirectStandardOutput=true; p.StartInfo.RedirectStandardError=true; p.StartInfo.CreateNoWindow=false;
    p.Start(); input=p.StandardInput.BaseStream; output=p.StandardOutput.BaseStream;
    byte[] nonce=new byte[16]; using(var rng=RandomNumberGenerator.Create()) rng.GetBytes(nonce);
    string key=Convert.ToBase64String(nonce);
    byte[] req=Encoding.ASCII.GetBytes("GET / HTTP/1.1\r\nHost: localhost\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: "+key+"\r\nSec-WebSocket-Version: 13\r\n\r\n");
    input.Write(req,0,req.Length); input.Flush();
    string header=""; while(!header.EndsWith("\r\n\r\n") && header.Length<8192) header+=(char)Read(1)[0];
    string expected; using(var sha=SHA1.Create()) expected=Convert.ToBase64String(sha.ComputeHash(Encoding.ASCII.GetBytes(key+"258EAFA5-E914-47DA-95CA-C5AB0DC85B11")));
    if(!header.StartsWith("HTTP/1.1 101") || !header.Contains(expected)) throw new Exception("WebSocket handshake failed");
  }
  byte[] Read(int n) {
    byte[] b=new byte[n]; int pos=0;
    while(pos<n) { var task=output.ReadAsync(b,pos,n-pos); if(!task.Wait(10000)) throw new TimeoutException(); int k=task.Result; if(k==0) {p.WaitForExit();throw new EndOfStreamException("wsl exit="+p.ExitCode+" "+p.StandardError.ReadToEnd());} pos+=k; }
    return b;
  }
  public void Send(string json) {
    byte[] b=Encoding.UTF8.GetBytes(json), mask=new byte[4]; if(b.Length>65535) throw new Exception("Probe message too large");
    using(var rng=RandomNumberGenerator.Create()) rng.GetBytes(mask);
    input.WriteByte(129); if(b.Length<126) input.WriteByte((byte)(128+b.Length)); else {input.WriteByte(254);input.WriteByte((byte)(b.Length>>8));input.WriteByte((byte)b.Length);}
    input.Write(mask,0,4); for(int i=0;i<b.Length;i++) b[i]^=mask[i%4]; input.Write(b,0,b.Length);input.Flush();
  }
  public string Receive() {
    byte[] h=Read(2); int n=h[1]&127; if((h[0]&15)!=1 || (h[0]&128)==0 || (h[1]&128)!=0) throw new Exception("Unsupported probe frame");
    if(n==126){var x=Read(2);n=x[0]*256+x[1];} else if(n==127) throw new Exception("Oversized probe frame");
    return Encoding.UTF8.GetString(Read(n));
  }
  public void Dispose() { if(p==null)return; try {input.Close(); if(!p.WaitForExit(2000))p.Kill();} finally{p.Dispose();} }
}
'@
$probe = $null
try {
  $probe = New-Object DockProbe($Distribution, $LinuxUser, $CodexPath)
  Write-Output 'Windows process -> wsl.exe -> Codex proxy: WebSocket OK'
  function Request($id, $method, $parameters) {
    $probe.Send((@{id=$id;method=$method;params=$parameters} | ConvertTo-Json -Depth 20 -Compress))
    for($i=0;$i -lt 200;$i++) {
      $r=$probe.Receive() | ConvertFrom-Json
      if($r.id -eq $id) {if($r.error){throw ('RPC error for '+$method+': '+$r.error.code+' '+$r.error.message)};return $r.result}
    }
    throw 'Response not received'
  }
  $null=Request 1 'initialize' @{clientInfo=@{name='codex_dock_probe';version='0.0.1'};capabilities=@{experimentalApi=$true}}
  $probe.Send('{"method":"initialized","params":{}}')
  Write-Output 'initialize: OK'
  $loaded=Request 2 'thread/loaded/list' @{}
  Write-Output ('Loaded sessions: '+@($loaded.data).Count)
  $id=3
  foreach($threadId in $loaded.data) {
    $r=Request $id 'thread/read' @{threadId=$threadId;includeTurns=$false}; $id++
    Write-Output ('Session '+$threadId+'; state='+$r.thread.status.type+'; directory='+$r.thread.cwd)
  }
  if($TestThread) {
    if($loaded.data -notcontains $TestThread){throw 'Test thread is not already loaded'}
    $r=Request 100 'thread/read' @{threadId=$TestThread;includeTurns=$false}
    if($r.thread.cwd -ne '/tmp/codex-dock-probe'){throw 'Only the dedicated probe directory is allowed'}
    if($ObserveOnly) {
      $history=Request 104 'thread/read' @{threadId=$TestThread;includeTurns=$true}
      $text=$history | ConvertTo-Json -Depth 60 -Compress
      foreach($marker in @('DOCK_LOCAL_OK','DOCK_WINDOWS_OK','DOCK_LOCAL_AFTER_DISCONNECT_OK')) {
        Write-Output ($marker+' present in history: '+$text.Contains($marker))
      }
      return
    }
    $null=Request 101 'thread/resume' @{threadId=$TestThread;excludeTurns=$true}
    Write-Output 'Subscribed to already loaded test thread'
    $r=Request 102 'turn/start' @{threadId=$TestThread;input=@(@{type='text';text='Antworte exakt mit DOCK_WINDOWS_OK. Keine Werkzeuge verwenden.'})}
    Write-Output ('Remote turn accepted: '+$r.turn.id)
    $deadline=[DateTime]::UtcNow.AddSeconds(50)
    while([DateTime]::UtcNow -lt $deadline) {
      $event=$probe.Receive() | ConvertFrom-Json
      if($event.method -eq 'item/agentMessage/delta'){Write-Output 'Live text delta received'}
      if($event.method -eq 'turn/completed'){Write-Output ('Turn completed: '+$event.params.turn.status);break}
    }
  }
} finally {if($probe){$probe.Dispose()}}
