'use strict';
// Calibration is tied to a single camera pose and a 768 x 432 image.
const RangeModel = (() => {
  function fit(points) {
    if(!Array.isArray(points) || points.length<3) throw Error('至少需要三个不同的纵向距离。');
    const list=points.map(p=>({d:Number(p.d),y:Number(p.y)})).sort((p,q)=>p.d-q.d);
    for(let i=0;i<list.length;i++){
      const p=list[i],q=list[i-1];
      if(!Number.isFinite(p.d)||!Number.isFinite(p.y)||p.d<0.5||p.d>20||p.y<1||p.y>=424)
        throw Error('请检查距离和落脚点，画面最底部无法用于标定。');
      if(q&&(p.d-q.d<0.2||q.y-p.y<3)) throw Error('距离越远，落脚点应越靠上。请检查重复值或顺序。');
    }
    const avg=fn=>list.reduce((n,p)=>n+fn(p),0)/list.length;
    const mx=avg(p=>1/p.d),my=avg(p=>p.y);
    const a=avg(p=>(1/p.d-mx)*(p.y-my))/avg(p=>(1/p.d-mx)**2), b=my-a*mx;
    if(!Number.isFinite(a)||!Number.isFinite(b)||a<=0||list.some(p=>p.y<=b+1))
      throw Error('无法拟合，请重新选点。');
    const residual=Math.max(...list.map(p=>Math.abs(a/(p.y-b)-p.d)));
    return {a,b,points:list,residual};
  }
  function label(v) {
    if(!Number.isFinite(v)||v<=0) return '待确认';
    if(v<=2) return '2米内';
    if(v>6) return '6米之外';
    return v.toFixed(1)+' 米';
  }
  function read(box,profile){
    const [l,t,r,y]=box;
    if(y>=424) return {v:null,why:'脚部出画或贴近下边缘'};
    if(l<=1||r>=767) return {v:null,why:'侧边裁切，落脚点待核对'};
    if(!profile) return {v:null,why:'需要当前机位的标定'};
    if(y<=profile.b+1) return {v:null,why:'落脚点超出模型范围'};
    return {v:profile.a/(y-profile.b),why:''};
  }
  function choose(boxes,zone,mode,profile) {
    const ids=boxes.map((_,i)=>i);
    if(mode==='fixed'){
      if(!zone) return {id:-1,v:null,why:'未指定站位'};
      const hits=ids.filter(i=>{
        const [l,t,r,y]=boxes[i];
        return l<zone[0] && r>zone[0] && y>zone[1] && y<zone[2] && t<175;
      });
      if(hits.length!==1)return {id:-1,v:null,why:hits.length?'多人重叠，目标不唯一':'指定站位未检出'};
      return {id:hits[0],...read(boxes[hits[0]],profile)};
    }
    if(!ids.length) return {id:-1,v:null,why:'本帧未检出人员'};
    // The lowest box bottom corresponds to the smallest estimated longitudinal distance.
    ids.sort((i,j)=>boxes[j][3]-boxes[i][3]);
    const id=ids[0], primary=read(boxes[id],profile);
    if(ids.length>1 && primary.v!==null && ids.some(k=>read(boxes[k],profile).v===null))
      return {id:-1,v:null,why:'其他人员位置不完整，最近者待确认'};
    return {id,...primary};
  }
  const overlap=(a,b)=>{
    const u=Math.max(0,Math.min(a[2],b[2])-Math.max(a[0],b[0]))*
            Math.max(0,Math.min(a[3],b[3])-Math.max(a[1],b[1]));
    return u/Math.max(1,(a[2]-a[0])*(a[3]-a[1])+(b[2]-b[0])*(b[3]-b[1])-u);
  };
  function series(clip,mode,profile,filter,fps){
    let last=null,history=[];
    return clip.frames.map(([time,boxes])=>{
      const p=choose(boxes,clip.zone,mode,profile), box=boxes[p.id];
      if(p.v===null||!last||time-last.time>1.6/fps||overlap(box,last.box)<0.55||
         Math.abs(p.v-last.v)>0.6||boxes.length!==last.count)history=[];
      if(p.v!==null)history.push(p.v);
      if(history.length>3)history.shift();
      last=p.v===null?null:{time,box,v:p.v,count:boxes.length};
      const median=filter&&history.length===3?[...history].sort((a,b)=>a-b)[1]:p.v;
      return {...p,value:median};
    });
  }
  return {fit,read,label,choose,series};
})();
if(typeof module!=='undefined') module.exports=RangeModel;
