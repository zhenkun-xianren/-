'use strict';
const $=id=>document.getElementById(id);
const {clips,fps,context}=dataset;
const M=RangeModel;
const C=RangeCalibration;
const original=C.initial(context,calibrationFile);
let index=0,frame=0,mode=clips[0].zone?'fixed':'nearest',profile=original.profile;
let all=[],timer=0,picking=-1,draft;
const clip=()=>clips[index];
const stop=()=>{clearInterval(timer);timer=0;$('play').textContent='▶ 播放'};
const dist=v=>v==null?'—':M.label(v);
const avg=a=>a.length?a.reduce((x,y)=>x+y,0)/a.length:NaN;
const path=n=>'frames/'+index+'/'+n+'.jpg';
let request=0;
function render(){
 const n=++request,c=clip(),j=frame,p=all[j],[t,boxes]=c.frames[j];
 const src=path(j);
 $('seek').value=j;
 const img=new Image();
 img.onload=()=>{
   if(n!==request)return;
   $('photo').src=src;
   $('time').textContent=(j+1)+' / '+all.length+' · '+t.toFixed(1)+' s';
   $('badge').textContent=mode==='nearest'?'纵向最近':'指定站位';
   $('distance').textContent=p.value==null?(boxes.length?'待确认':'未检出'):M.label(p.value);
   $('distance').className=p.value==null?'unknown':'';
   $('reason').textContent=[p.why,p.review].filter(Boolean).join(' · ')||
      (mode==='fixed'?'按固定站位筛选，忽略其他人员':'按可见落脚点估算前后远近');
   $('num').textContent=p.review?(p.count?p.count+' 人 + ':'')+(boxes.length-p.count)+' 待确认':p.count+' 人';
   const b=boxes[p.id];
   $('bottom').textContent=b?b[3]+' px':'—';
   $('score').textContent=b?b[4].toFixed(3):'—';
   $('raw').textContent=dist(p.v);
   let svg='';
   if($('guides').checked&&profile&&!clip().poseUncertain){
     for(const d of [2,3,4,5,6]){
       const y=profile.b+profile.a/d;
       if(y<20||y>=430)continue;
       svg+='<path d="M0 '+y+'H768" stroke="#cce9ed" stroke-width="1.2" stroke-opacity=".86" stroke-dasharray="6 6"/><rect x="4" y="'+(y-17)+'" width="33" height="18" rx="3" fill="#142d38" opacity=".91"/><text x="9" y="'+(y-4)+'" font-size="12" fill="#ecf8ff">'+d+' m</text>';
     }
   }
   if(b){
     const [l,top,r,y]=b,clr=p.value==null?'#ffcc72':'#61f5d0';
     const msg=p.value==null?'待确认':M.label(p.value),x=Math.min(668,l);
     svg+='<rect x="'+l+'" y="'+top+'" width="'+(r-l)+'" height="'+(y-top)+'" fill="none" stroke="#142531" stroke-width="4"/><rect x="'+l+'" y="'+top+'" width="'+(r-l)+'" height="'+(y-top)+'" fill="none" stroke="'+clr+'" stroke-width="2.5"/>';
     svg+='<rect rx="5" x="'+x+'" y="'+Math.max(0,top-29)+'" width="96" height="26" fill="'+clr+'"/><text x="'+(x+48)+'" text-anchor="middle" y="'+Math.max(19,top-10)+'" font-size="16" font-weight="bold" fill="#142832">'+msg+'</text>';
     if(p.v!=null)svg+='<circle cx="'+(l+r)/2+'" cy="'+y+'" r="4.5" fill="#fff" stroke="#173339" stroke-width="2"/>';
   }
   if(picking>=0){
     const y=+$('y'+picking).value;
     if(y>0)svg+='<path d="M0 '+y+'H768" stroke="#ffd069" stroke-width="2"/>';
   }
   $('ink').innerHTML=svg;
   $('cursor').setAttribute('transform','translate('+plotX(j)+' 0)');
 };
 img.onerror=()=>{if(n!==request)return;stop();$('photo').removeAttribute('src');$('ink').innerHTML='';$('distance').textContent='画面缺失';$('reason').textContent='请保留回放页旁的 frames 文件夹。';for(const id of ['num','score','raw','bottom'])$(id).textContent='—'};
 img.src=src;
}
function goto(j){frame=Math.min(all.length-1,Math.max(0,j));render()}
function play(){
 if(timer){stop();return}
 cancelPoint();if(frame===all.length-1)goto(0);
 $('play').textContent='Ⅱ 暂停';
 timer=setInterval(()=>{if(frame+1>=all.length)stop();else goto(frame+1)},1000/fps/Number($('speed').value));
}
function plotX(j){return 36+950*j/Math.max(1,all.length-1)}
function chart(){
 const y=v=>112-14*Math.min(7,v);
 let svg='',line='',dots='',last=null;
 for(const v of [2,4,6]){
   svg+='<text x="12" y="'+(y(v)+5)+'" font-size="14" fill="#556b78">'+v+'</text><path d="M36 '+y(v)+'H986" stroke="#e2e9ea"/>';
 }
 const values=[];
 all.forEach((p,j)=>{
   const x=plotX(j),v=p.value;
   if(v==null)dots+='<path d="M'+x+' 104v8" stroke="#a2b4ba" stroke-width="3"/>';
   else {
     values.push(v);
     const yy=y(v<=2?2:v>6?6.4:v);
     line+=(last==null?'M':'L')+x+' '+yy+' ';
     dots+='<circle cx="'+x+'" cy="'+yy+'" r="2.8" fill="#007662"/>';
   }
   last=v;
 });
 $('plot').innerHTML=svg+'<path stroke="#208479" fill="none" stroke-width="2" d="'+line+'"/>'+dots+'<path id="cursor" d="M0 9V118" stroke="#db8621" stroke-width="2.5"/>';
 $('tally').textContent='有读数 '+values.length+' / '+all.length+' 帧';
 $('avg').textContent=values.length&&values.every(v=>v>2&&v<=6)&&mode==='fixed'?'有效帧平均 '+avg(values).toFixed(2)+' 米':'分区显示 · 2 米内 / 6 米之外';
}
function update(){
 stop();const c=clip();
 if(!c.zone)mode='nearest';
 all=M.series(c,mode,profile,$('smooth').checked,fps);
 $('fixed').disabled=!c.zone;
 for(const m of ['nearest','fixed'])$(m).setAttribute('aria-pressed',String(m===mode));
 $('seek').max=all.length-1;
 $('profile').textContent=c.poseUncertain?'姿态未确认 · 保留人员检测，暂停本段测距。':
   profile?(profile.name+' · '+context.cameraId+' / '+context.poseId+' · 镜头移动后请重新标定。'):
   (original.error||'未标定 · 请先设置三个已知距离的落脚点。');
 if(c.poseUncertain)cancelPoint();
 for(let i=0;i<3;i++)$('point'+i).disabled=!!c.poseUncertain;
 $('note').textContent=c.note||'新录像未指定固定站位。';
 $('size').textContent='768 × 432 · '+fps+' 帧/秒';
 chart();goto(frame);
}
clips.forEach((c,i)=>$('clips').add(new Option(c.title,String(i))));
$('clips').onchange=()=>{index=+$('clips').value;frame=0;update()};
for(const m of ['nearest','fixed'])$(m).onclick=()=>{mode=m;update()};
$('smooth').onchange=update;$('guides').onchange=render;
$('seek').oninput=e=>{stop();goto(+e.target.value)};
$('back').onclick=()=>{stop();goto(frame-1)};
$('next').onclick=()=>{stop();goto(frame+1)};
$('play').onclick=play;$('speed').onchange=()=>{if(timer){stop();play()}};
$('plot').onclick=e=>{
 const point=new DOMPoint(e.clientX,e.clientY).matrixTransform($('plot').getScreenCTM().inverse());
 stop();goto(Math.round((point.x-36)/950*(all.length-1)));
};
function download(name,content,type){
 const url=URL.createObjectURL(new Blob([content],{type}));
 const a=document.createElement('a');a.href=url;a.download=name;a.click();setTimeout(()=>URL.revokeObjectURL(url),10000);
}
$('export').onclick=()=>{
 const c=clip(),active=c.poseUncertain?null:profile;
 const lines=['片段序号,片内秒,模式,检测人数,检测分数,框底行,原始纵向估算(米),当前显示,无读数原因,三帧中位数开关,标定系数A,标定系数B,摄像头,安装版本,原始框数,待确认原因,姿态未确认'];
 let source;
 try{source=C.identity(context)}catch{source=null}
 all.forEach((p,j)=>{
  const [t,boxes]=c.frames[j],b=boxes[p.id];
  lines.push([index+1,t,mode,p.count,b?b[4]:'',b?b[3]:'',p.v==null?'':p.v.toFixed(4),dist(p.value),p.why,$('smooth').checked?'开':'关',active?.a??'',active?.b??'',source?.cameraId??'',source?.poseId??'',boxes.length,p.review,c.poseUncertain?'是':'否'].join(','));
 });
 download('range-'+(index+1)+'-'+mode+'.csv','\ufeff'+lines.join('\r\n'),'text/csv;charset=utf-8');
};
function cancelPoint(){
 picking=-1;$('screen').style.cursor='';$('instruction').hidden=true;
 for(const el of $('points').children)el.classList.remove('active');
}
function message(msg,isError=false){
 $('validation').textContent=msg;$('validation').className=isError?'error':'';
}
function validate(){
 try{
  C.identity(context);
  draft=C.fit([0,1,2].map(i=>({y:$('y'+i).value,d:$('d'+i).value})));
  message('标定点最大回算差 '+(draft.residual*100).toFixed(1)+' 厘米。请另用其他距离验证。',draft.residual>.5);
 }catch(e){draft=null;message(e.message,true)}
 $('apply').disabled=$('save').disabled=!draft||draft.residual>.5;
}
function setPoints(list){
 for(let i=0;i<3;i++){
   $('y'+i).value=list[i].y;$('d'+i).value=list[i].d;
 }
 cancelPoint();validate();
}
for(let i=0;i<3;i++){
 const group=document.createElement('div');group.className='point';
 group.innerHTML='<button id="point'+i+'">点选位置 '+(i+1)+'</button><label><input type="number" min=".5" max="20" step=".1" id="d'+i+'">米</label><label>第 <input type="number" min="1" max="423" step="1" id="y'+i+'">行</label>';
 $('points').append(group);
 $('point'+i).onclick=()=>{
   stop();cancelPoint();picking=i;group.classList.add('active');
   $('instruction').textContent='点击双脚接地点的中间位置 · 点 '+(i+1);$('instruction').hidden=false;
   $('screen').style.cursor='crosshair';$('screen').scrollIntoView({block:'center'});render();
 };
 $('y'+i).oninput=$('d'+i).oninput=validate;
}
function initial(){
 setPoints(original.profile?.points??[0,1,2].map(i=>({y:'',d:i+3})));
}
$('screen').onclick=e=>{
 if(picking<0)return;
 const rect=$('screen').getBoundingClientRect();
 $('y'+picking).value=Math.round((e.clientY-rect.top)*432/rect.height);
 cancelPoint();validate();render();$('editor').scrollIntoView({block:'nearest'});
};
$('calibrate').onclick=()=>{stop();$('editor').hidden=false;$('editor').scrollIntoView({block:'nearest'})};
$('close').onclick=()=>{cancelPoint();$('editor').hidden=true;render()};
$('apply').onclick=()=>{
 validate();if($('apply').disabled)return;
 cancelPoint();profile={...draft,name:'手动标定'};update();
 message('已应用到本次回放。更换角度后应重新取点。');
};
$('save').onclick=()=>{
 validate();if($('save').disabled)return;
 download('calibration-'+context.cameraId+'-'+context.poseId+'.json',JSON.stringify(C.encode(context,draft.points),null,2),'application/json');
};
$('import').onclick=()=>$('pick').click();
$('pick').onchange=async()=>{
 const file=$('pick').files[0];if(!file)return;
 try{
  if(file.size>16000)throw Error('标定文件太大');
  const parsed=JSON.parse(await file.text());
  const fit=C.decode(context,parsed);setPoints(fit.points);
  if(!$('apply').disabled)message('已读入标定点，请核对机位后选择应用。');
 }catch(e){message('载入失败。'+e.message,true)}
 $('pick').value='';
};
$('reset').onclick=()=>{profile=original.profile;initial();update();message('已恢复该录像的初始状态。')};
initial();update();
