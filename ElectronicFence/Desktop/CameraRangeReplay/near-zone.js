'use strict';
// Offline experiment only. Inputs are person boxes in the existing 768 x 432 view.
// No detection, actuator output, image labels or known test distances enter this stage.
const NearZone=(()=>{
const M=typeof module!=='undefined'?require('./engine.js'):RangeModel;
const LIMIT=3, BAND=0.5;
const W=768,H=432,BOTTOM=H-8;

function evidence(box,profile){
 const [left,top,right,bottom,score]=box;
 if(!profile||!Number.isFinite(profile.a)||!Number.isFinite(profile.b)||profile.a<=0||
    ![left,top,right,bottom,score].every(Number.isFinite)||score<.60||
    left<=1||right>=W-1||top<=1||bottom>H||left>=right||top>=bottom)return 'unknown';
 if(bottom>=BOTTOM){
  // A cut-off box cannot measure depth. Only flag it if the 3 m line is in view
  // above the clipping margin and there is substantial visible person evidence.
  const line=profile.b+profile.a/LIMIT;
  if(line>0&&line<BOTTOM&&right-left>=W/8&&bottom-top>=H*.60)return 'possible';
  return 'unknown';
 }
 const d=M.read(box,profile).v;
 if(!Number.isFinite(d)||d<=0)return 'unknown';
 if(d<LIMIT-BAND)return 'insideEstimate';
 if(d<=LIMIT+BAND)return 'boundary';
 return 'outsideEstimate';
}

// At 5 fps a pedestrian can move most of a box width between samples.
// Use height for scale, and require a unique correspondence in both directions.
function compatible(a,b,dt){
 const h=Math.min(a[3]-a[1],b[3]-b[1]);
 const w=Math.min(a[2]-a[0],b[2]-b[0]);
 if(h<=0||w<=0||Math.max(a[3]-a[1],b[3]-b[1])>1.25*h)return false;
 const dx=Math.abs(a[0]+a[2]-b[0]-b[2])/2;
 const intersection=Math.min(a[2],b[2])-Math.max(a[0],b[0]);
 return dx<=h*Math.min(.4,2*dt+.05)&&intersection>=.25*w&&Math.abs(a[3]-b[3])<=.10*h;
}

function review(clip,profile,fps){
 if(!Number.isFinite(fps)||fps<=0)throw Error('Invalid sample rate');
 if(clip.poseUncertain)profile=null;
 let prior=null;
 return clip.frames.map(([t,boxes],frame)=>{
  const pending=clip.personReview?.[frame]||{};
  const raw=boxes.map((box,k)=>pending[k]?'review':evidence(box,profile));
  const dt=prior?t-prior.t:Infinity;
  const recent=dt>0&&dt<=Math.min(.4,1.6/fps);
  const states=raw.map((state,i)=>{
   if(!recent||!profile||(state!=='possible'&&state!=='unknown'))return state;
   const matches=prior.boxes.map((b,j)=>compatible(boxes[i],b,dt)?j:-1).filter(j=>j>=0);
   if(matches.length!==1)return state;
   const j=matches[0], match=prior.boxes[j];
   if(prior.raw[j]!=='possible'||boxes.some((b,k)=>k!==i&&compatible(b,match,dt)))return state;
   if(state==='possible')return 'repeatedPossible';
   // One narrowed or edge-cropped box may follow strong evidence. It cannot
   // seed another continuation, override visible feet, or create a missing box.
   const [l,top,r,bottom,score]=boxes[i];
   if(bottom>=BOTTOM&&bottom<=H&&top>1&&score>=.60&&
      r-l>=W/12&&bottom-top>=H*.60)return 'continuedPossible';
   return state;
  });
  prior={t,boxes,raw};
  // No boxes means no detections, not evidence that the zone is clear.
  return states;
 });
}
return {review};
})();
if(typeof module!=='undefined')module.exports=NearZone;
