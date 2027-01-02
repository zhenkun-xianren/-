'use strict';
// Keep original timestamps, detections and box indices intact for comparison.
const fs=require('node:fs');
const path=require('node:path');
const {createHash}=require('node:crypto');
module.exports=function loadSamples(dir){
 const raw=fs.readFileSync(path.join(dir,'samples.json'));
 const data=JSON.parse(raw.toString('utf8').replace(/^\uFEFF/,''));
 const file=path.join(dir,'person-review.json');
 if(!fs.existsSync(file))return data;
 const review=JSON.parse(fs.readFileSync(file,'utf8'));
 if(review.format!=='person-review-v1'||review.clips.length!==data.clips.length||
    review.samplesSha256!==createHash('sha256').update(raw).digest('hex'))
  throw Error('Review belongs to different samples. Rebuild with --review-only');
 for(const [i,c] of data.clips.entries())c.personReview=review.clips[i];
 return data;
};
