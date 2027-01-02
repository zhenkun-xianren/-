'use strict';
// Calibration files carry observations and a capture identity, never trusted coefficients.
const RangeCalibration = (() => {
  const format='rear-range-v2';
  const keys=['cameraId','poseId','sourceWidth','sourceHeight','width','height'];
  function identity(c) {
    const validId=v=>typeof v==='string'&&/^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$/.test(v);
    if(!c||!validId(c.cameraId)||!validId(c.poseId))
      throw Error('缺少摄像头或安装版本，请先核实录像的机位。');
    if(c.width!==768||c.height!==432||
       ![c.sourceWidth,c.sourceHeight].every(n=>Number.isSafeInteger(n)&&n>0)||
       Math.abs(c.sourceWidth/c.sourceHeight-768/432)>.015)
      throw Error('录像画幅信息无效。');
    return Object.fromEntries(keys.map(k=>[k,c[k]]));
  }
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
  // Three observations on one transverse line, ordered by image column.
  // Keep the original longitudinal fit separate from this approximate correction.
  function lateral(line) {
    const {depth,center,left,right}=line||{};
    if(![depth,center,left?.x,right?.x,left?.offset,right?.offset].every(Number.isFinite)||
       depth<.5||depth>20||!(left.x>1&&left.x<center&&center<right.x&&right.x<767)||
       left.offset<.2||right.offset<.2||left.offset>20||right.offset>20)
      throw Error('请核对同一横线上的中间位置和两侧实测点。');
    const a=depth*(center-left.x)/left.offset,b=depth*(right.x-center)/right.offset;
    if(Math.min(a,b)<50||Math.max(a,b)>5000||Math.max(a,b)>1.5*Math.min(a,b))
      throw Error('两侧横移标定不一致，请复核。');
    return {center,focal:depth*(right.x-left.x)/(left.offset+right.offset)};
  }
  function decode(context,file) {
    const expected=identity(context);
    if(file?.format!==format)throw Error('标定文件版本不匹配。旧标定须核实原机位后重新取点。');
    const actual=identity(file.context);
    if(keys.some(k=>actual[k]!==expected[k]))
      throw Error('摄像头、安装版本或画幅不同，未载入这套标定。');
    if(!Array.isArray(file.points)||file.points.length!==3||
       !file.points.every(p=>Number.isFinite(p?.y)&&Number.isFinite(p?.d)))
      throw Error('请提供三个有效的标定点。');
    const model=fit(file.points);
    if(model.residual>.5)throw Error('标定点回算偏差过大，请重新标定。');
    if(file.transverse!==undefined)model.lateral=lateral(file.transverse);
    return model;
  }
  function encode(context,points,transverse) {
    const packet={format,context:identity(context),points};
    if(transverse!==undefined)packet.transverse=transverse;
    packet.points=decode(context,packet).points;
    return packet;
  }
  function initial(context,file) {
    try{
      identity(context);
      if(file==null)return {profile:null,error:''};
      return {profile:{...decode(context,file),name:'原录像试算'},error:''};
    }catch(e){return {profile:null,error:e.message}}
  }
  return {identity,fit,decode,encode,initial};
})();
if(typeof module!=='undefined') module.exports=RangeCalibration;
