'use strict';
const assert=require('node:assert/strict');
const fs=require('node:fs');
const path=require('node:path');
const C=require('./calibration.js');
const M=require('./engine.js');
const N=require('./near-zone.js');

const profile={a:600,b:150};
const box=(x,w=140)=>[x,120,x+w,430,.88];
const a=box(25),b=box(120),other=box(510),edge=box(0,95);
const boundary=[25,90,130,350,.8],far=[20,100,90,250,.9];
const frames=rows=>rows.map((boxes,i)=>[i/5,boxes]);
const run=(rows,p=profile)=>N.review({frames:frames(rows)},p,5);
assert.deepEqual(run([[a],[b,far],[other],[],[other]]),
 [['possible'],['repeatedPossible','outsideEstimate'],['possible'],[],['possible']]);
assert.deepEqual(run([[a],[edge],[edge]]),[['possible'],['continuedPossible'],['unknown']]);
assert.deepEqual(run([[a],[b,box(100)]]).at(-1),['possible','possible']);
assert.deepEqual(run([[box(50),a],[b]]).at(-1),['possible']);
assert.deepEqual(run([[a],[boundary],[far]]),[['possible'],['boundary'],['outsideEstimate']]);
assert.deepEqual(run([[a,far]],null),[['unknown','unknown']]);
assert.deepEqual(run([[a]],{a:900,b:150}),[['unknown']]);
assert.deepEqual(run([[box(25,55),[50,130,160,430,.4],[20,95,130,410,.95]]]),
 [['unknown','unknown','insideEstimate']]);
assert.deepEqual(N.review({poseUncertain:true,frames:frames([[a],[b,far]])},profile,5),
 [['unknown'],['unknown','unknown']]);
assert.deepEqual(N.review({frames:[[0,[a]],[.6,[a]]]},profile,5),[['possible'],['possible']]);
assert.throws(()=>N.review({frames:[]},profile,0));
const mixed={frames:frames([[a,far],[b],[b]]),personReview:{0:{0:'projection'},1:{0:'partial'}}};
assert.deepEqual(N.review(mixed,profile,5),[['review','outsideEstimate'],['review'],['possible']]);
const filtered=M.series(mixed,'nearest',profile,true,5);
assert.equal(filtered[0].id,1);
assert.equal(filtered[0].count,1);
assert.equal(filtered[0].value,null); // do not substitute a farther person when the nearest is uncertain
assert.equal(filtered[1].id,-1);
assert.equal(filtered[1].count,0);
assert.match(filtered[1].why,/待确认/);
assert.equal(filtered[2].id,0);
assert.equal(mixed.frames[0][1].length,2);
if(!process.argv[2])console.log('Near-zone tests passed: lateral motion, ambiguity, cut-off, gap, pose and review.');

function counts(values){
 const result={};
 for(const v of values)result[v]=(result[v]||0)+1;
 return result;
}

if(process.argv[2]){
 const dir=path.resolve(process.argv[2]);
 const load=file=>JSON.parse(fs.readFileSync(path.resolve(dir,file),'utf8').replace(/^\uFEFF/,''));
 const data=require('./load-samples.js')(dir);
 const model=C.decode(data.context,load('calibration.json'));
 const reviewed=data.clips.map(c=>N.review(c,model,data.fps));
 // Only the evaluator uses known test stations. Never label a whole scene by one person.
 const stations=data.clips.map((c,i)=>{
  const states=reviewed[i];
  const target=c.zone?c.frames.map(([,boxes],j)=>{
   const k=M.choose(boxes,c.zone,'fixed',null).id;
   return k<0?'noMatch':states[j][k];
  }):null;
  return {title:c.title,reference:c.ref,frames:c.frames.length,
          target:target?counts(target):null,allBoxes:counts(states.flat())};
 });
 const passers=process.argv[3]?load(process.argv[3]).map(s=>{
  const c=data.clips[s.clip];
  assert.equal(c.title,s.clipTitle);
  assert.equal(s.distanceMetres,null,'Unmeasured crossings are for continuity review only');
  assert.equal(s.personIndices.length,s.timestamps.length);
  assert.equal(s.personIndices.length,s.baseline.length);
  const states=s.personIndices.map((k,j)=>{
   const frame=s.start+j;
   assert.equal(c.frames[frame][0],s.timestamps[j]);
   assert(Number.isInteger(k)&&c.frames[frame][1][k]);
   return reviewed[s.clip][frame][k];
  });
  return {title:s.title,clip:s.clip,start:s.start,frames:states.length,
          distanceMetres:null,before:counts(s.baseline),after:counts(states),states};
 }):[];
 const result={context:data.context,stations,passers};
 console.log(JSON.stringify(result,null,2));
}
