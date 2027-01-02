'use strict';
// Measurement consumes a fitted model. File binding and fitting live in calibration.js.
const RangeModel = (() => {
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
  const reasons={projection:'疑似投影',glare:'强光遮挡',partial:'边缘局部目标',duplicate:'疑似重复框'};
  function choose(boxes,zone,mode,profile,pending={}) {
    const ids=boxes.map((_,i)=>i).filter(i=>!pending[i]);
    if(boxes.length&&!ids.length)return {id:-1,v:null,why:'人员身份待确认'};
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
  function summarize(boxes,pending={}){
    const flags=Object.keys(pending);
    return {count:boxes.length-flags.length,review:flags.map(k=>reasons[pending[k]]||'待复核').join('、')};
  }
  function series(clip,mode,profile,filter,fps){
    if(clip.poseUncertain)profile=null;
    let last=null,history=[];
    return clip.frames.map(([time,boxes],j)=>{
      const pending=clip.personReview?.[j]||{};
      const flags=Object.keys(pending);
      const {count,review}=summarize(boxes,pending);
      const p=choose(boxes,clip.zone,mode,profile,pending), box=boxes[p.id];
      if(mode==='nearest'&&p.v!==null&&flags.some(k=>pending[k]!=='duplicate'&&boxes[k][3]>=box[3])){
        p.v=null;p.why='最近目标待确认';
      }
      if(clip.poseUncertain&&p.id>=0)p.why='机位姿态未确认，暂停测距';
      if(p.v===null||!last||time-last.time>1.6/fps||overlap(box,last.box)<0.55||
         Math.abs(p.v-last.v)>0.6||count!==last.count)history=[];
      if(p.v!==null)history.push(p.v);
      if(history.length>3)history.shift();
      last=p.v===null?null:{time,box,v:p.v,count};
      const median=filter&&history.length===3?[...history].sort((a,b)=>a-b)[1]:p.v;
      return {...p,value:median,count,review};
    });
  }
  return {read,label,choose,series,summarize,overlap};
})();
if(typeof module!=='undefined') module.exports=RangeModel;
