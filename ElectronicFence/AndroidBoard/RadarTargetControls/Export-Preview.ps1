[CmdletBinding()]
param([Parameter(Mandatory=$true)][string]$Evidence,[Parameter(Mandatory=$true)][string]$Output)
$ErrorActionPreference='Stop'
$images=[ordered]@{}
foreach($scene in 'person','item','car'){
    foreach($bits in '11','01','10','00'){
        $key="$scene-$bits"
        $bytes=[IO.File]::ReadAllBytes((Join-Path $Evidence "controls-$key.png"))
        if([BitConverter]::ToString($bytes,0,8) -ne '89-50-4E-47-0D-0A-1A-0A' -or
           [BitConverter]::ToString($bytes,16,8) -ne '00-00-05-00-00-00-03-20'){throw "Invalid preview $key"}
        $images[$key]='data:image/png;base64,'+[Convert]::ToBase64String($bytes)
    }
}
$document=@'
<!doctype html>
<html lang="zh-CN">
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; img-src data:; style-src 'unsafe-inline'; script-src 'unsafe-inline'">
<title>SR71Radar · 雷达分类开关预览</title>
<style>
*{box-sizing:border-box}body{margin:0;background:#020609;color:#e7f3fc;font:15px/1.5 "Microsoft YaHei",sans-serif}
main{width:min(1280px,100%,calc((100vh - 116px)*1.6));min-width:min(100%,700px);margin:0 auto}
header,footer,nav{display:flex;align-items:center;flex-wrap:wrap;gap:10px}header{min-height:68px;justify-content:space-between}
header,footer{padding:10px}h1{font-size:18px;margin:0}span,footer{color:#a0b6c9;font-size:14px}button{font:inherit;cursor:pointer;touch-action:manipulation}
nav button{border:1px solid #29485c;background:#0a1622;color:#bed3e3;border-radius:8px;padding:5px 16px}
nav button[aria-pressed="true"]{background:#093d47;color:#68f1ff;border-color:#31d0e1}
section{position:relative;outline:1px solid #284459}img{display:block;width:100%;height:auto}
section button{position:absolute;top:77.75%;width:17.265625%;height:7.25%;background:transparent;border:0;border-radius:11px;padding:0}
#person{left:64.0625%}#item{left:82.109375%}
section button:hover,section button:focus-visible{outline:2px solid #fff;outline-offset:2px}
footer{justify-content:space-between}output{color:#79dfef}output.alert{color:#ffab96}
@media(max-width:720px){header,footer{justify-content:center;gap:5px}nav{gap:6px}nav button{font-size:13px;padding:5px 12px}}
</style>
<main>
<header>
<h1>雷达分类开关 <span>　离线预览</span></h1>
<nav aria-label="模拟入区目标"><span>区域内目标</span>
<button data-scene="person">疑似人</button><button data-scene="item">固定物</button><button data-scene="car">疑似车</button>
</nav></header>
<section aria-label="安卓板界面模拟">
<img id="screen" alt="四路雷达主画面，右侧双视频下方有两个分类开关" width="1280" height="800">
<button aria-label="检测人" id="person"></button><button aria-label="检测物" id="item"></button>
</section>
<footer><span>点击画面中的「检测人」或「检测物」试切换。仅模拟，未连接设备。</span><output aria-live="polite"></output></footer>
</main>
<script>
const images=__IMAGES__;
const el=id=>document.getElementById(id), output=document.querySelector("output");
let scene="person",human=true,item=true;
function show(){
  const alarm=scene==="person"?human:item;
  el("screen").src=images[scene+"-"+Number(human)+Number(item)];
  el("person").setAttribute("aria-pressed",String(human));
  el("item").setAttribute("aria-pressed",String(item));
  document.querySelectorAll("nav button").forEach(b=>b.setAttribute("aria-pressed",String(b.dataset.scene===scene)));
  const label={person:"疑似人",item:"固定物",car:"疑似车"}[scene];
  output.textContent=label+"在区域内 · "+(alarm?"触发雷达报警":"保留显示，不参与雷达报警和制动");
  output.className=alarm?"alert":"";
}
document.querySelectorAll("nav button").forEach(b=>b.onclick=()=>{scene=b.dataset.scene;show()});
el("person").onclick=()=>{human=!human;show()};
el("item").onclick=()=>{item=!item;show()};
show();
</script>
</html>
'@
New-Item -ItemType Directory -Path $Output -Force |Out-Null
$doc=$document.Replace('__IMAGES__',($images|ConvertTo-Json -Compress))
[IO.File]::WriteAllText((Join-Path $Output '雷达分类开关.html'),$doc,[Text.UTF8Encoding]::new($false))
Copy-Item -LiteralPath "$Evidence\controls-person-11.png" -Destination "$Output\检测人开启.png" -Force
Copy-Item -LiteralPath "$Evidence\controls-person-01.png" -Destination "$Output\检测人关闭.png" -Force
