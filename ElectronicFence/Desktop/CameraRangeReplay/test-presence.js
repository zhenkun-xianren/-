'use strict';
const assert=require('node:assert/strict');
const fs=require('node:fs'),path=require('node:path');
const M=require('./engine'),N=require('./near-zone'),C=require('./calibration');
const P=require('./presence'),load=require('./load-samples');
const ctx={cameraId:'sample',poseId:'A',width:768,height:432,sourceWidth:768,sourceHeight:432};
const pts=[3,4,5].map(d=>({d,y:120+600/d}));
const transverse={depth:4,center:384,left:{x:144,offset:2},right:{x:624,offset:2}};
const file=C.encode(ctx,pts,transverse),profile=C.decode(ctx,file);
assert.equal(profile.lateral.focal,480);
assert(Math.abs(P.guide(384,3,profile)-320)<1e-6);
assert(P.guide(144,5,profile)>P.guide(384,5,profile));
assert.equal(P.guide(144,5,C.fit(pts)),P.guide(384,5,C.fit(pts)));
assert(!C.decode(ctx,C.encode(ctx,pts)).lateral);
for(const bad of [null,{}, {...transverse,depth:0},{...transverse,center:600},
  {...transverse,left:{x:0,offset:1}},{...transverse,right:{x:624,offset:-2}}])
 assert.throws(()=>C.decode(ctx,{...file,transverse:bad}));
assert.throws(()=>C.decode({...ctx,poseId:'B'},file));
const box=(d,x=384,score=.9)=>[x-40,70,x+40,120+600/d,score];
const near=box(2.7),middle=box(4,530),far=box(6,200);
const clipped=[300,91,430,430,.84],edge=[0,100,80,429,.82],weak=box(2.7,180,.4);
const make=frames=>({frames:frames.map((boxes,j)=>[j/5,boxes])});
const pair=s=>[s.near,s.wide];
const flags=(boxes,params={},p=profile)=>pair(P.series({...make([boxes]),...params},p,5)[0]);
for(const [boxes,nearFlag,wide] of [
 [[], 'none','none'],[[near,far,middle],'hit','hit'],[[far,middle],'none','hit'],
 [[far],'none','none'],[[box(3)],'hit','hit'],[[box(3.1)],'hit','hit'],
 [[box(3.2)],'none','hit'],[[box(5)],'none','hit'],[[box(5.1)],'none','hit'],
 [[box(5.2)],'none','none'],[[box(4,720)],'none','hit'],
 [[box(4.95,705)],'none','none'],[[box(4.8,600)],'none','maybe'],
 [[clipped,far],'maybe','maybe'],[[clipped,middle],'maybe','hit'],
 [[weak,middle],'unknown','hit'],[[edge,far],'unknown','maybe'],
 [[near,edge,weak],'hit','hit'],[[weak,far],'unknown','unknown']
]){
 for(const b of [boxes,[...boxes].reverse()])assert.deepEqual(flags(b),[nearFlag,wide]);
}
assert.deepEqual(flags([edge],{poseUncertain:true}),['unknown','unknown']);
assert.deepEqual(flags([near,clipped],{},null),['unknown','unknown']);
assert.deepEqual(flags([near,far],{zone:[1,0,1],ref:10}),['hit','hit']);
assert.deepEqual(flags([edge,middle],{personReview:{0:{0:'duplicate'}}}),['none','hit']);
for(const reason of ['projection','glare','partial','duplicate']){
 const personReview={0:{0:reason}};
 assert.deepEqual(flags([edge],{personReview}),['unknown','unknown']);
 assert.deepEqual(flags([clipped,near],{personReview}),['hit','hit']);
}
const crossing=make([[near,far],[far,near],[middle],[],[far],[clipped],[],[edge]]);
assert.deepEqual(P.series(crossing,profile,5).map(pair),[
 ['hit','hit'],['hit','hit'],['none','hit'],['none','none'],['none','none'],
 ['maybe','maybe'],['none','none'],['unknown','maybe']]);
assert.throws(()=>P.series(crossing,profile,0));
const dim=box(4,530,.51);
const replay=rows=>P.series(make(rows),profile,5).map(pair);
assert.deepEqual(replay([[middle],[dim],[dim],[dim],[dim],[dim]]).map(s=>s[1]),
 ['hit','maybe','maybe','maybe','maybe','unknown']);
for(const rows of [[[middle],[],[dim]],[[middle,middle],[dim]],[[middle],[dim,dim]],
 [[middle],[box(4,530,.4)]],[[far],[dim]],[[clipped],[dim]]])
 assert.deepEqual(replay(rows).at(-1),['unknown','unknown']);
assert.deepEqual(replay([[near],[box(2.7,384,.5)]]).at(-1),['maybe','maybe']);
const gaps=make([[middle],[dim]]);
gaps.frames[1][0]=1;
assert.equal(P.series(gaps,profile,5)[1].wide,'unknown');
assert.equal(P.series({...make([[middle],[dim]]),personReview:{1:{0:'projection'}}},profile,5)[1].wide,'unknown');
const strength={none:0,unknown:1,maybe:2,hit:3};
function check(c,p,fps){
 const z=P.series(c,p,fps),original=N.review(c,p,fps);
 const reversed={frames:c.frames.map(([t,b])=>[t,[...b].reverse()]),
   poseUncertain:c.poseUncertain,personReview:{}};
 for(const [i,flags] of Object.entries(c.personReview||{})){
   reversed.personReview[i]=Object.fromEntries(Object.entries(flags).map(([k,v])=>[c.frames[i][1].length-1-k,v]));
 }
 const other=P.series(reversed,p,fps);
 const counts=()=>({hit:0,maybe:0,unknown:0,none:0});
 const report=()=>({frames:0,near:counts(),wide:counts()});
 const summary={all:report(),multi:report(),station:report(),reviewed:0,clipped:0};
 function add(row,s){
   row.frames++;row.near[s.near]++;row.wide[s.wide]++;
 }
 assert.equal(z.length,c.frames.length);
 for(const [j,s] of z.entries()){
   const boxes=c.frames[j][1],pending=c.personReview?.[j]||{};
   assert.equal(s.people.length,boxes.length);
   assert.deepEqual(pair(s),pair(other[j]));
   assert.deepEqual(s.people,[...other[j].people].reverse());
   assert(strength[s.near]<=strength[s.wide]);
   add(summary.all,s);
   if(M.summarize(boxes,pending).count>1)add(summary.multi,s);
   const id=c.zone?M.choose(boxes,c.zone,'fixed',p,pending).id:-1;
   if(id>=0)add(summary.station,s.people[id]);
   for(const [k,person] of s.people.entries()){
     assert(strength[person.near]<=strength[person.wide]);
     if(pending[k]){
       summary.reviewed++;
       assert.equal(person.state,'review');
       assert.deepEqual(pair(person),['unknown','unknown']);
     }else{
       assert(strength[s.near]>=strength[person.near]&&strength[s.wide]>=strength[person.wide]);
     }
     if(/possible/i.test(original[j][k])){
       assert.deepEqual(pair(person),['maybe','maybe']);
       summary.clipped++;
     }
   }
 }
 return summary;
}
check(crossing,profile,5);
module.exports=check;
if(require.main===module){
 const dir=process.argv[2];
 if(!dir)console.log('Zone presence, crossings, boundary, clipping, calibration and review tests passed.');
 else{
   const data=load(dir),file=path.join(dir,'calibration.json');
   const p=fs.existsSync(file)?C.decode(data.context,JSON.parse(fs.readFileSync(file,'utf8').replace(/^\uFEFF/,''))):null;
   console.log(JSON.stringify(data.clips.map(c=>check(c,p,data.fps)),null,2));
 }
}
