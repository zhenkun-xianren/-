'use strict';
const assert=require('node:assert/strict');
const fs=require('node:fs');
const path=require('node:path');
const M=require('./engine.js');
const points=[{d:3,y:350},{d:4,y:300},{d:6,y:250}];
const prof=M.fit(points);
assert(Math.abs(prof.a-600)<1e-8);
assert(Math.abs(prof.b-150)<1e-8);
assert.throws(()=>M.fit(points.slice(0,2)));
assert.throws(()=>M.fit([points[0],...points.slice(0,2)]));
assert.throws(()=>M.fit([...points.slice(0,2),{d:6,y:425}]));
assert.throws(()=>M.fit([...points.slice(0,2),{d:6,y:330}]));
assert.deepEqual([1,2,2.1,4,6,6.01,null,Infinity].map(M.label),['2米内','2米内','2.1 米','4.0 米','6.0 米','6米之外','待确认','待确认']);
const near=[100,120,170,350,.63],far=[300,125,350,250,.92],cut=[280,130,380,430,.87];
const choose=(boxes,mode='nearest')=>M.choose(boxes,[330,210,320],mode,prof);
assert.equal(choose([far,near]).id,1);
assert.equal(choose([near,far],'fixed').id,1);
assert.equal(choose([near],'fixed').v,null);
assert.equal(choose([near,cut]).v,null);
assert.equal(choose([]).v,null);
assert.equal(choose([far,far],'fixed').v,null);
assert.equal(M.read(near,null).v,null);
assert.equal(M.read([0,90,220,330,.8],prof).v,null);
const motion={frames:[350,351,340,0,334].map((y,i)=>[i/5,y?[[100,120,170,y,.81]]:[]])};
const series=M.series(motion,'nearest',prof,true,5);
assert.equal(series[2].value,series[0].v);
assert.equal(series[3].value,null);
assert.equal(series[4].value,series[4].v);
console.log('Calibration, boundaries, occlusion, target selection and smoothing passed.');
if(process.argv[2]){
 const dir=path.resolve(process.argv[2]);
 const data=JSON.parse(fs.readFileSync(path.join(dir,'samples.json')));
 const results=[];
 for(const [i,c] of data.clips.entries()){
  c.frames.forEach((row,j)=>assert(fs.existsSync(path.join(dir,'frames',String(i),j+'.jpg'))));
  for(const mode of c.zone?['fixed','nearest']:['nearest']){
   const s=M.series(c,mode,data.profile,true,data.fps);
   const valid=s.filter(v=>v.value!==null).map(v=>v.value);
   s.forEach((r,j)=>{
    assert(r.value===null||Number.isFinite(r.value)&&r.value>0);
    if(r.v===null)assert.equal(r.value,null);
    if(!data.profile)assert.equal(r.value,null);
    if(r.id>=0)assert(c.frames[j][1][r.id]);
   });
   const mean=valid.length?valid.reduce((a,b)=>a+b)/valid.length:null;
   results.push({clip:c.title,mode,n:s.length,readable:valid.length,mean,
    withinReference:(mode==='fixed'&&Number.isFinite(c.ref))?valid.filter(x=>Math.abs(x-c.ref)<=.5).length:null});
  }
 }
 console.table(results);
 fs.writeFileSync(path.join(dir,'replay-test.json'),JSON.stringify(results,null,2));
}
