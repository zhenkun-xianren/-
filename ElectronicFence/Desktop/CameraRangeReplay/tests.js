'use strict';
const assert=require('node:assert/strict');
const fs=require('node:fs');
const path=require('node:path');
const M=require('./engine.js');
const C=require('./calibration.js');
const points=[{d:3,y:350},{d:4,y:300},{d:6,y:250}];
const prof=C.fit(points);
assert(Math.abs(prof.a-600)<1e-8);
assert(Math.abs(prof.b-150)<1e-8);
assert.throws(()=>C.fit(points.slice(0,2)));
assert.throws(()=>C.fit([points[0],...points.slice(0,2)]));
assert.throws(()=>C.fit([...points.slice(0,2),{d:6,y:425}]));
assert.throws(()=>C.fit([...points.slice(0,2),{d:6,y:330}]));
const context={cameraId:'camera-a',poseId:'mount-01',sourceWidth:1280,sourceHeight:720,width:768,height:432};
const file=JSON.parse(JSON.stringify(C.encode(context,points)));
assert.deepEqual(C.decode(context,{...file,a:-1,b:-1}),prof);
assert.deepEqual(C.initial(context,null),{profile:null,error:''});
assert.equal(C.initial(context,file).profile.a,prof.a);
for(const bad of [{cameraId:'camera-b'},{poseId:'mount-02'},{poseId:''},{width:720},
                  {sourceWidth:1920,sourceHeight:1080},{sourceHeight:0},{cameraId:'=foo'}]){
 const other={...context,...bad};
 assert.throws(()=>C.decode(other,file));
 assert.throws(()=>C.decode(context,{...file,context:other}));
 assert.equal(C.initial(other,file).profile,null);
}
for(const bad of [{format:'rear-range-v1',width:768,height:432,points},{...file,context:null},
                  {...file,points:[...points,points[0]]},{...file,points:[null,...points.slice(1)]},
                  {...file,points:[{d:3,y:'350'},...points.slice(1)]},
                  {...file,points:[{d:3,y:350},{d:4,y:345},{d:6,y:210}]}]){
 assert.throws(()=>C.decode(context,bad));
 assert(C.initial(context,bad).error);
 assert.equal(C.initial(context,bad).profile,null);
}
assert.equal(C.initial(undefined,file).profile,null);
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
const unstable=M.series({...motion,poseUncertain:true},'nearest',prof,true,5);
assert(unstable.every(p=>p.v===null&&p.value===null));
assert.deepEqual(unstable.map(p=>p.id),series.map(p=>p.id));
assert.deepEqual(M.series(motion,'nearest',prof,true,5),series);
console.log('Calibration isolation, pitch flag, boundaries, occlusion, selection and smoothing passed.');
if(process.argv[2]){
 const dir=path.resolve(process.argv[2]);
 const readJson=f=>JSON.parse(fs.readFileSync(f,'utf8').replace(/^\uFEFF/,''));
 const data=require('./load-samples.js')(dir);
 assert(!('profile' in data),'Expected calibration outside samples.json');
 const filename=path.join(dir,'calibration.json');
 const present=fs.existsSync(filename);
 if(present)assert(fs.statSync(filename).size<=16000,'Oversized calibration file');
 const {profile,error}=C.initial(data.context,present?readJson(filename):null);
 assert(!error,error);
 if(present)assert(profile,'Expected a usable calibration');
 const results=[];
 for(const [i,c] of data.clips.entries()){
  c.frames.forEach((row,j)=>assert(fs.existsSync(path.join(dir,'frames',String(i),j+'.jpg'))));
  for(const mode of c.zone?['fixed','nearest']:['nearest']){
   const s=M.series(c,mode,profile,true,data.fps);
   const valid=s.filter(v=>v.value!==null).map(v=>v.value);
   s.forEach((r,j)=>{
    assert(r.value===null||Number.isFinite(r.value)&&r.value>0);
    if(r.v===null)assert.equal(r.value,null);
    if(!profile||c.poseUncertain)assert.equal(r.value,null);
    if(r.id>=0){
     assert(c.frames[j][1][r.id]);
     assert(!c.personReview?.[j]?.[r.id]);
    }
    assert.equal(r.count,c.frames[j][1].length-Object.keys(c.personReview?.[j]||{}).length);
   });
   const mean=valid.length?valid.reduce((a,b)=>a+b)/valid.length:null;
   results.push({clip:c.title,mode,n:s.length,readable:valid.length,mean,
    withinReference:(mode==='fixed'&&Number.isFinite(c.ref))?valid.filter(x=>Math.abs(x-c.ref)<=.5).length:null});
  }
 }
 console.table(results);
 fs.writeFileSync(path.join(dir,'replay-test.json'),JSON.stringify(results,null,2));
}
