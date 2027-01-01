import {test} from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import {fileURLToPath} from 'node:url';
import {spawnSync} from 'node:child_process';
import {analyze} from './record.mjs';
const read=name=>JSON.parse(fs.readFileSync(new URL(name,import.meta.url),'utf8'));
const s={...read('session.json'),采集编号:'DEMO',同组编号:'SIM',场景:'合成测试',来源:'模拟',雷达编号:4,方向:'右',现场依据:'模拟输入'};
const ev={...read('event.json'),开始毫秒:0,结束毫秒:1,对象代号:'A',动作或现象:'测试',依据:'测试'};
const header='(10.000100) can0 64A#0100040000000000';
const point='(10.001200) can0 64B#029D341D47A00080';
const bytes=(...a)=>Buffer.from(a.join('\n')+'\n');
const p=bytes(header,point);
test('coordinate fields match protocol sample and aligned time',()=>{
  const d=analyze(s,p);
  const a=d.records[1];
  assert.deepEqual([a.x_m,a.y_m,a.vx_mps,a.vy_mps,a.dyn,a.rcs_dbsm,a.id,a.seq,a.ms],[2.9,3,0,-56.5,0,0,2,4,1]);
  assert.equal(d.cycles[0].status,'结构完整');
});
test('isolate interfaces, directions and signal types',()=>{
  for(const [i,n] of ['前','后','左','右'].entries()){
    const d=analyze({...s,方向:n,雷达编号:i+1},bytes(header.replace('64A','6'+(i+1)+'A'),point.replace('64B','6'+(i+1)+'B'),point.replace('can0','can2')));
    assert.equal(d.summary.目标报文,1);
    assert.equal(d.summary.其他报文,1);
  }
  assert.throws(()=>analyze({...s,方向:'前'},p));
  assert.throws(()=>analyze(s,bytes(point)));
});
test('empty frame, duplicate ID, malformed frame, orphan and missing payload',()=>{
  const d=analyze(s,bytes(point,header,point,point,'(10.100000) can0 64A#0000050000000000','(10.200000) can0 64A#0100060000000000','broken'));
  assert.deepEqual(d.cycles.map(x=>x.status),['不完整或重复','完整空周期','不完整或重复']);
  assert.equal(d.summary.无头目标帧,1);
  assert.equal(d.summary.无法解析,1);
  assert.equal(d.summary.时间倒退,1);
});
test('normal wrap and reset remain distinct',()=>{
  const h=(seq,t)=>'('+t+'.000000) can0 64A#00'+seq+'0000000000';
  const r=analyze(s,bytes(h('FFFF',1),h('0000',2),h('0004',3),h('0000',4),h('0000',5)));
  assert.deepEqual(r.cycles.map(x=>x.sequence),['首帧','正常回卷','跳号','归零','重复']);
});
test('null means unknown, reject conflicting or outside labels',()=>{
  assert.ok(analyze(s,p).summary.缺项.includes('现场人数'));
  assert.throws(()=>analyze({...s,场景:'无人背景'},p));
  assert.throws(()=>analyze({...s,事件:[{...ev,实际类别:'人'}]},p));
  assert.throws(()=>analyze({...s,事件:[{...ev,结束毫秒:3}]},p));
  assert.throws(()=>analyze({...s,事件:[{...ev,对应点号:8}]},p));
  assert.throws(()=>analyze({...s,事件:['人','无人'].map(k=>({...ev,实际类别:k,依据级别:'现场确认'}))},p));
  assert.equal(analyze({...s,事件:[{...ev,对应点号:2}]},p).summary.事件核对[0].区间匹配报文数,1);
});
test('offline creation, no overwrite, altered content rejected',()=>{
  const temp=fs.mkdtempSync(path.join(os.tmpdir(),'capture-format-'));
  const f=path.join(temp,'form.json'),raw=path.join(temp,'raw.log'),dest=path.join(temp,'out');
  const run=(...args)=>spawnSync(process.execPath,[fileURLToPath(new URL('record.mjs',import.meta.url)),...args],{encoding:'utf8'});
  fs.writeFileSync(f,JSON.stringify(s));
  fs.writeFileSync(raw,p);
  const built=run('build',raw,f,dest);
  assert.equal(built.status,0,built.stderr);
  assert.notEqual(run('build',raw,f,dest).status,0);
  assert.equal(run('verify',dest).status,0);
  fs.appendFileSync(path.join(dest,'02_原始.log'),'X');
  assert.notEqual(run('verify',dest).status,0);
  for(const item of fs.readdirSync(dest))fs.unlinkSync(path.join(dest,item));
  fs.rmdirSync(dest);fs.unlinkSync(raw);fs.unlinkSync(f);fs.rmdirSync(temp);
});
