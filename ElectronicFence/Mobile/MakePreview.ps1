param([string]$OutputPath = "RadarDemo.html")
$ErrorActionPreference = "Stop"
$project = Join-Path $PSScriptRoot "RadarView\app"
$data = [IO.File]::ReadAllText("$project\build\test-output\demo.json")
$page = [IO.File]::ReadAllText("$project\src\main\assets\radar.html")
$css = @"
<style>
@media (min-width:860px){
 html{background:radial-gradient(ellipse at 12% 20%,#0b1e2e 0%,#040911 70%);min-height:100%}
 body{max-width:1150px;padding:14px 26px 28px;display:grid;grid-template-columns: minmax(430px,1.4fr) minmax(344px,1fr);gap:14px 22px;align-items:start}
 header{grid-column:1/-1;border-bottom:1px solid var(--line);height:60px;font-size:21px;padding:0 0 13px}
 #sources{grid-column:1;grid-row:2;margin:0}#modes{grid-column:2;grid-row:2;margin:0;padding:5px}
 #modes button{font-size:15px;padding:11px 3px}
 #state{grid-column:2;grid-row:3;align-self:center;padding:4px 0;margin:0}
 #detail{margin-top:9px;font-size:14px}
 #tabs{grid-row:3;grid-column:1;align-self:center}#tabs button{font-size:16px;padding:13px 0}
 #scope{grid-column:1;grid-row:4/8;margin:0}
 #metrics{grid-column:2;grid-row:4;margin:0}
 #stats{padding:11px 10px 20px} #stats b{font-size:22px}
 #heading{padding:17px 14px 12px}
 #list{max-height:235px}#list button{height:47px;font-size:14px}
 #guide{grid-row:5;grid-column:2;margin:0}#actions{grid-row:6;grid-column:2;padding:0}#actions button{padding:14px}
 #foot{grid-column:2;grid-row:6;text-align:left;font-size:13px;line-height:1.9}
 .legend{font-size:13px}.tools{padding:11px 14px}
 #scale button{font-size:15px;padding:7px 14px}
}
</style>
"@
if ($data -match '<') { throw "Invalid simulation sample" }
$page = $page.Replace('</style>', "</style>`n$css")
$page = $page.Replace('</html>', "<script>window.fixture=$data;demo(0)</script></html>")
[IO.File]::WriteAllText([IO.Path]::GetFullPath($OutputPath),$page,[Text.UTF8Encoding]::new($false))
