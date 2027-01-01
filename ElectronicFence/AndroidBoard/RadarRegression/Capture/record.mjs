// Offline SR71 evidence archive. No access to CAN, ADB or the live application.
import fs from 'node:fs';
import path from 'node:path';
import {createHash} from 'node:crypto';
import {fileURLToPath} from 'node:url';
import {isDeepStrictEqual} from 'node:util';
const here=path.dirname(fileURLToPath(import.meta.url));
const read=p=>fs.readFileSync(p,'utf8').replace(/^\uFEFF/,'');
const json=p=>JSON.parse(read(p));
const save=(p,x)=>fs.writeFileSync(p,x,{encoding:'utf8',flag:'wx'});
const pretty=x=>JSON.stringify(x,null,2)+'\n';
const hash=bytes=>createHash('sha256').update(bytes).digest('hex');
const check=(ok,message)=>{ if(!ok) throw Error(message) };
const count=x=>Number.isSafeInteger(x)&&x>=0;
const text=x=>typeof x==='string' && x.trim()!=='' && !/[\r\n]/.test(x);
const template=json(path.join(here,'session.json'));
const event=json(path.join(here,'event.json'));
const names=['','前','后','左','右'];
const known=x=>text(x)&&!['未知','待填','未记录','待核实'].includes(x);
const keys=(a,b)=>a && isDeepStrictEqual(Object.keys(a).sort(),Object.keys(b).sort());
const dedup=a=>[...new Set(a)];
function validate(s){
  check(keys(s,template)&&s.格式==='SR71-1','采集单字段或格式版本有误');
  for(const k in template) if(typeof template[k]==='string') check(text(s[k]),'空字段 '+k);
  check(/^[a-zA-Z0-9_-]{3,64}$/.test(s.采集编号)&&known(s.同组编号),'请填写采集编号和同组编号');
  check(['现场','模拟'].includes(s.来源),'来源须标明现场或模拟');
  check(/^([+-](0\d|1[0-3]):[0-5]\d|[+-]14:00|未知)$/.test(s.时区),'时区应为 UTC 偏移或未知');
  check(/^\w+$/.test(s.CAN接口),'CAN 接口格式错误');
  check([1,2,3,4].includes(s.雷达编号)&&s.方向===names[s.雷达编号],'方向与雷达编号不一致');
  check(['静止','移动','未知'].includes(s.叉车状态),'叉车状态错误');
  check(Array.isArray(s.证据索引)&&s.证据索引.every(text)&&Array.isArray(s.事件),'索引或事件格式有误');
  for(const n of [s.现场人数,s.其他车辆数]) check(n===null||count(n),'人数和车辆数用非负整数，未知用 null');
  check(s.雷达型号==='SR71','当前只支持 SR71 报文');
  check(['待复核','调试','历史回归','独立验证'].includes(s.用途),'未定义用途');
  check(s.来源!=='模拟'||s.用途!=='独立验证','模拟不可冒充现场独立验证');
  check(s.场景!=='无人背景'||s.现场人数===0,'无人背景必须确认人数为零');
  for(const e of s.事件){
    check(keys(e,event),'事件字段与模板不一致');
    for(const k in event) if(typeof event[k]==='string') check(text(e[k]),'事件缺少 '+k);
    check(count(e.开始毫秒)&&count(e.结束毫秒)&&e.开始毫秒<=e.结束毫秒,'时间区间必须按先后填写');
    check(e.时间误差毫秒===null||count(e.时间误差毫秒),'时间误差无效');
    check(e.对应点号===null||(count(e.对应点号)&&e.对应点号<=255),'点号范围错误');
    check(['人','固定物','移动车辆','其他移动物','无人','未知'].includes(e.实际类别),'类别未定义');
    check(['现场确认','现场描述对齐','待核实'].includes(e.依据级别),'依据级别未定义');
    check((e.实际类别==='未知')===(e.依据级别==='待核实'),'待核实事件一律标为未知，不能作真值');
    if(e.依据级别!=='待核实') check(known(e.依据)&&known(s.现场依据),'现场证据缺失');
    if(e.实际类别==='无人') check(e.对应点号===null,'无人是时间段信息，不能绑定目标点号');
    if(e.实际类别==='人') check(s.现场人数!==0,'现场人数为零却标注有人');
    if(e.实际类别==='移动车辆') check(s.其他车辆数!==0,'其他车辆数为零却标注车辆');
  }
  for(const [i,e] of s.事件.entries()) for(const other of s.事件.slice(0,i)){
    if(other.结束毫秒<e.开始毫秒||other.开始毫秒>e.结束毫秒||[e,other].some(x=>x.实际类别==='未知')) continue;
    const pair=[e.实际类别,other.实际类别];
    check(!(pair.includes('人')&&pair.includes('无人')),'同一时间有人与无人冲突');
    if(e.对应点号!==null&&other.对应点号===e.对应点号) check(e.实际类别===other.实际类别&&e.对象代号===other.对象代号,'同一时间同一点号对应不同对象');
  }
}
const r=(n,k=3)=>Number(n.toFixed(k));
function decode(b){
  const x=((b.readUInt16BE(2)&2047)-1024)/10;
  const y=((b.readUInt16BE(1)>>>3)-5000)/10;
  const vx=(((b.readUInt16BE(5)>>>5)&511)-256)/4;
  const vy=((b.readUInt16BE(4)>>>6)-512)/4;
  return {id:b[0],x_m:x,y_m:y,vx_mps:vx,vy_mps:vy,dyn:b[6]&7,rcs_dbsm:b[7]/2-64,
    range_m:r(Math.hypot(x,y)),angle_deg:x===0&&y===0?null:r(Math.atan2(x,y)*180/Math.PI),speed_mps:r(Math.hypot(vx,vy))};
}
export function analyze(s,bytes){
  validate(s);
  const off=16*s.雷达编号;
  const records=[],cycles=[],firmware=[],canTypes={};
  let first=null,last=null,zero=null,prev=null,cycle=null,orphan=0,seqZero=0,wrapped=0,duplicate=0,reverse=0,skip=0,maxGap=0;
  let targetCount=0,other=0,errors=0,regress=0;
  const issues=[];
  const lines=bytes.toString('utf8').replace(/^\uFEFF/,'').split(/\r?\n/);
  const finish=()=>{
    if(!cycle) return;
    cycle.actual=cycle.ids.size;
    delete cycle.ids;
    cycle.status=cycle.duplicates||cycle.actual!==cycle.expected?'不完整或重复':cycle.expected===0?'完整空周期':'结构完整';
    cycles.push(cycle);
  };
  for(let i=0;i<lines.length;i++){
    const l=lines[i].trim();
    if(!l) continue;
    const m=/^\((\d+)\.(\d{1,6})\)\s+(\w+)\s+([\dA-Fa-f]{3,8})#([\dA-Fa-f]*)$/.exec(l);
    if(!m){errors++;issues.push({line:i+1,issue:'无法解析'});continue}
    const us=Number(m[1])*1000000+Number(m[2].padEnd(6,'0'));
    check(Number.isSafeInteger(us),'原始时间超出安全范围');
    if(first===null) first=us;
    if(us<last){regress++;issues.push({line:i+1,issue:'原始时间倒退'})}
    last=us;
    if(m[3]!==s.CAN接口){other++;continue}
    const code=parseInt(m[4],16)-off;
    const kind=({[0x60a]:'header',[0x60b]:'target',[0x201]:'state',[0x404]:'region',[0x700]:'heartbeat'})[code];
    if(!kind){other++;continue}
    if(m[5].length!==16){errors++;issues.push({line:i+1,issue:'所选雷达帧长度无效'});continue}
    const b=Buffer.from(m[5],'hex');
    const row={line:i+1,us,can_id:m[4].toUpperCase(),kind,hex:m[5].toUpperCase()};
    canTypes[kind]=(canTypes[kind]||0)+1;
    if(kind==='heartbeat') firmware.push([...b.subarray(0,3)].join('.'));
    if((kind==='header'||kind==='target')&&zero===null) zero=us;
    if(kind==='header'){
      finish();
      const seq=b.readUInt16BE(1);
      let flag='首帧',gap=null;
      if(prev){
        gap=us-prev.us;
        maxGap=Math.max(maxGap,gap);
        const d=(seq-prev.seq)&65535;
        if(prev.seq===65535&&seq===0){wrapped++;flag='正常回卷'}
        else if(seq===0&&prev.seq!==0){seqZero++;flag='归零'}
        else if(d===0){duplicate++;flag='重复'}
        else if(d>=32768){reverse++;flag='倒退'}
        else if(d>1){skip++;flag='跳号'}
        else flag='连续';
      }
      prev={seq,us};
      cycle={header_line:i+1,us,seq,expected:b[0],ids:new Set(),duplicates:0,gap_us:gap,sequence:flag};
      Object.assign(row,{seq,expected:b[0],interface_version:b[3]>>>4});
    }
    if(kind==='target'){
      targetCount++;
      Object.assign(row,decode(b),{header_line:cycle?.header_line??null,seq:cycle?.seq??null});
      if(!cycle) orphan++;
      else {
        if(cycle.ids.has(b[0])) cycle.duplicates++;
        cycle.ids.add(b[0]);
      }
    }
    records.push(row);
  }
  finish();
  check(zero!==null&&cycles.length,'所选方向没有有效列表头，核对接口和方向');
  const rel=us=>Math.round(us/1000)-Math.round(zero/1000);
  for(const x of [...records,...cycles]) x.ms=rel(x.us);
  const end=rel(last);
  const links=s.事件.map(e=>{
    check(e.结束毫秒<=end,'事件超出本段原始时间范围');
    const points=records.filter(x=>x.kind==='target'&&x.ms>=e.开始毫秒&&x.ms<=e.结束毫秒&&
      (e.对应点号===null||x.id===e.对应点号));
    if(e.对应点号!==null)check(points.length>0,'标记的点号未在指定区间上报，请改为 null 并注明缺点');
    return {...e,区间匹配报文数:points.length};
  });
  const missing=['现场人数','其他车辆数'].filter(k=>s[k]===null);
  for(const k of ['现场依据','背景与遮挡','设备与安装','板端版本','优化模式','雷达配置','叉车状态','时区','场景','场地代号','采集位置','采集时间依据','报警配置','回放对照']) if(!known(s[k])) missing.push(k);
  if(!s.事件.length) missing.push('分段现场标注');
  const incomplete=cycles.filter(c=>c.status==='不完整或重复').length;
  const notes=[];
  if(s.来源==='模拟') notes.push('模拟记录不得替代现场');
  if(s.叉车状态!=='静止')notes.push('不属于已确认的静车工况');
  if(errors||regress||orphan||incomplete)notes.push('含格式、时间或完整性异常，须核对');
  if(seqZero||skip||reverse||duplicate) notes.push('测量序号存在不连续');
  if(!firmware.length)notes.push('未见心跳，不能推定设备离线');
  if(missing.length)notes.push('有未知字段');
  if(s.事件.some(e=>e.依据级别==='待核实'))notes.push('存在待核实事件');
  const summary={格式:s.格式,编号:s.采集编号,来源:s.来源,原始SHA256:hash(bytes),文件首帧微秒:first,文件末帧微秒:last,
    原始跨度秒:r((last-first)/1e6,6),相对零点微秒:zero,相对终点毫秒:end,当前通道帧数:canTypes,
    心跳版本:dedup(firmware),其他报文:other,目标报文:targetCount,列表头:cycles.length,完整空周期:cycles.filter(c=>c.status==='完整空周期').length,
    不完整或重复周期:incomplete,无头目标帧:orphan,归零次数:seqZero,正常回卷:wrapped,跳号次数:skip,重复序号:duplicate,序号倒退:reverse,
    最大列表间隔毫秒:maxGap/1000,无法解析:errors,时间倒退:regress,缺项:missing,提示:notes,事件核对:links};
  return {summary,records,cycles,issues};
}

function create(folder,raw,form){
  check(!fs.existsSync(folder),'不覆盖已有记录，请使用新编号或新修订目录');
  const s=json(form);
  const bytes=fs.readFileSync(raw);
  const {summary:q,records,cycles,issues}=analyze(s,bytes);
  const md=['# '+s.采集编号+'　'+s.场景,'',
    '方向为'+s.方向+'雷达，通道 '+s.雷达编号+'。叉车状态为'+s.叉车状态+'。'+s.来源+'记录，未自动加入验收基准。','',
    '| 核对项 | 结果 |','|---|---|',
    '| 现场人数 / 其他车辆数 | '+(s.现场人数??'未知')+' / '+(s.其他车辆数??'未知')+' |',
    '| 记录跨度 | '+q.原始跨度秒+' 秒 |',
    '| CAN 列表头 / 目标报文 | '+q.列表头+' / '+q.目标报文+' |',
    '| 完整空周期 / 不完整或重复周期 | '+q.完整空周期+' / '+q.不完整或重复周期+' |',
    '| 序号归零 / 跳号 / 正常回卷 | '+q.归零次数+' / '+q.跳号次数+' / '+q.正常回卷+' |',
    '| 最大列表间隔 | '+q.最大列表间隔毫秒+' 毫秒 |',
    '| 格式异常 / 时间倒退 / 无头目标帧 | '+q.无法解析+' / '+q.时间倒退+' / '+q.无头目标帧+' |',
    '| 心跳版本 | '+(q.心跳版本.join('、')||'未见')+' |','',
    '**现场依据**　'+s.现场依据,'','**问题反馈**　'+s.问题反馈,'',
    '**缺项**　'+(q.缺项.join('、')||'未发现必查字段缺失'),'',
    '**待复核**　'+(q.提示.join('。')||'请核对现场依据及时间对齐。'),'',
    '## 事件','',
    ...q.事件核对.map(e=>'- '+e.开始毫秒+' 至 '+e.结束毫秒+' 毫秒，'+e.对象代号+'，'+e.实际类别+'，'+e.动作或现象+'。'+e.依据级别+'。'+e.依据),
    '','区间内的报文只用于关联，不自动作为逐帧真值。结构完整的周期仍可能被程序的序号和超时规则拒绝。',
    '','原始 SHA-256 为 '+q.原始SHA256,''];
  const jl=a=>a.map(x=>JSON.stringify(x)+'\n').join('');
  const data={'00_记录摘要.md':md.join('\n'),'01_采集单.json':pretty(s),'02_原始.log':bytes,'03_报文.jsonl':jl(records),
    '04_周期.jsonl':jl(cycles),'05_质量.json':pretty(q),'06_异常行.jsonl':jl(issues)};
  fs.mkdirSync(path.dirname(folder),{recursive:true});
  fs.mkdirSync(folder);
  const sums={};
  for(const [name,content] of Object.entries(data)){
    save(path.join(folder,name),content);
    sums[name]=hash(content);
  }
  save(path.join(folder,'sha256.json'),pretty(sums));
  verify(folder);
}
function verify(folder){
  const sums=json(path.join(folder,'sha256.json'));
  const required=['00_记录摘要.md','01_采集单.json','02_原始.log','03_报文.jsonl','04_周期.jsonl','05_质量.json','06_异常行.jsonl'];
  check(isDeepStrictEqual(Object.keys(sums).sort(),required.sort()),'清单项目不完整');
  for(const name of required) check(hash(fs.readFileSync(path.join(folder,name)))===sums[name],'文件损坏或已修改 '+name);
  const s=json(path.join(folder,'01_采集单.json'));
  const result=analyze(s,fs.readFileSync(path.join(folder,'02_原始.log')));
  check(isDeepStrictEqual(result.summary,json(path.join(folder,'05_质量.json'))),'质量统计不一致');
  for(const [n,rows] of [['03_报文.jsonl',result.records],['04_周期.jsonl',result.cycles],['06_异常行.jsonl',result.issues]]){
    check(hash(rows.map(x=>JSON.stringify(x)+'\n').join(''))===sums[n],'重算不一致 '+n);
  }
  console.log(s.采集编号+' 已核对，归档完整性通过，现场真值仍需独立核实');
}
if(process.argv[1]&&path.resolve(process.argv[1])===fileURLToPath(import.meta.url)){
  const [cmd,a,b,c]=process.argv.slice(2);
  if(cmd==='build'&&a&&b&&c) create(path.resolve(c),a,b);
  else if(cmd==='verify'&&a) verify(a);
  else throw Error('node record.mjs build <原始日志> <采集单> <新目录> 或 node record.mjs verify <记录目录>');
}
