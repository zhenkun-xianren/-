'use strict';
// Offline per-frame zone occupancy. No station labels, ranking or person IDs.
const ZonePresence=(()=>{
 const M=typeof module!=='undefined'?require('./engine.js'):RangeModel;
 const N=typeof module!=='undefined'?require('./near-zone.js'):NearZone;
 const label={none:'未检出',unknown:'待确认',maybe:'疑似有人',hit:'有人'};
 const strength={none:0,unknown:1,maybe:2,hit:3};
 const margin=.10; // One-sided sampling tolerance in metres, not an accuracy claim.
 const cutoff=limit=>limit+margin+1e-9;
 function scale(x,profile){
   const l=profile.lateral;
   return l?Math.hypot(1,(x-l.center)/l.focal):1;
 }
 function guide(x,limit,profile){
   return profile.b+profile.a*scale(x,profile)/limit;
 }
 function within(depth,range,limit){
   if(range<=cutoff(limit))return 'hit';
   // The coarse lateral fit can move a person across a boundary. Keep a
   // tentative indication close to it, never a hit based on depth alone.
   if(depth<=cutoff(limit)&&range<=limit+.4)return 'maybe';
   return 'none';
 }
 function evidence(box,state,profile){
   const both=value=>({near:value,wide:value,state});
   if(state==='review')return both('unknown');
   if(state==='unknown'){
     // At a side edge only part of a passing person may still be visible.
     // Use the less restrictive band if even a ray to the edge fits it.
     // Never promote an edge fragment to a measured person or a near hit.
     const [l,t,r,y,score]=box,L=profile?.lateral;
     if(L&&score>=.60&&l>=0&&t>1&&r<=768&&y<=432&&
        (l<=1||r>=767)&&r-l>=48&&y-t>=432*.55&&
        Number.isFinite(profile.a)&&profile.a>0&&y>profile.b+1){
       const d=profile.a/(y-profile.b),edge=Math.max(L.center,768-L.center);
       if(d<=cutoff(3)&&d*Math.hypot(1,edge/L.focal)<=5)
         return {near:'unknown',wide:'maybe',state:'side'};
     }
     return both('unknown');
   }
   if(['possible','repeatedPossible','continuedPossible'].includes(state))
     return both('maybe');
   const depth=M.read(box,profile).v;
   if(!(depth>0&&Number.isFinite(depth)))return both('unknown');
   const range=depth*scale((box[0]+box[2])/2,profile);
   if(!Number.isFinite(range))return both('unknown');
   return {near:within(depth,range,3),wide:within(depth,range,5),state};
 }
 // A short confidence dip must still have a current, complete person box.
 // Only sustain an existing band. Never start one from weak evidence.
 function support(previous,t,boxes,k,profile,anchors){
   const b=boxes[k],[l,top,r,y,score]=b;
   if(!profile||!(score>=.45&&score<.60&&top>1&&l>1&&r<767&&y<424&&l<r&&top<y))
     return null;
   const matches=previous.boxes.map((a,i)=>M.overlap(a,b)>=.60?i:-1).filter(i=>i>=0);
   if(matches.length!==1)return null;
   const i=matches[0],prior=previous.people[i],anchor=previous.anchors[i],a=previous.boxes[i];
   if(anchor==null||t-anchor>.8+1e-6||Math.abs(a[3]-y)>8||
      boxes.some((other,j)=>j!==k&&M.overlap(a,other)>=.60))return null;
   const fresh=evidence(b,'continued',profile);
   const keep=key=>[prior[key],fresh[key]].every(s=>s==='hit'||s==='maybe')?'maybe':'unknown';
   if(keep('wide')!=='maybe')return null;
   anchors[k]=anchor;
   return {near:keep('near'),wide:'maybe',state:'continued'};
 }
 function series(clip,profile,fps){
   if(clip.poseUncertain)profile=null;
   const states=N.review(clip,profile,fps);
   let previous=null;
   return clip.frames.map(([t,boxes],j)=>{
     const dt=previous?t-previous.t:Infinity,anchors=[];
     const people=boxes.map((b,k)=>{
       const state=states[j][k];
       if(state==='unknown'&&dt>0&&dt<=Math.min(.4,1.6/fps)){
         const kept=support(previous,t,boxes,k,profile,anchors);
         if(kept)return kept;
       }
       if(['insideEstimate','boundary','outsideEstimate'].includes(state))anchors[k]=t;
       return evidence(b,state,profile);
     });
     previous={t,boxes,people,anchors};
     const flags=clip.personReview?.[j]||{};
     const active=people.filter((_,k)=>flags[k]!=='duplicate');
     function aggregate(key){
       if(people.length&&!active.length)return 'unknown';
       return active.reduce((best,p)=>strength[p[key]]>strength[best]?p[key]:best,'none');
     }
     return {near:aggregate('near'),wide:aggregate('wide'),people};
   });
 }
 return {series,label,margin,guide};
})();
if(typeof module!=='undefined')module.exports=ZonePresence;
