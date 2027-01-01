"""Strictly offline comparison of accepted cycles. No inferred person ground truth."""
import csv
import hashlib
import json
import sys
from pathlib import Path

root=Path(sys.argv[1])
def require(ok,message):
    if not ok: raise ValueError(message)
def digest(p): return hashlib.sha256(p.read_bytes()).hexdigest()
def rows(p):
    with p.open(encoding='utf-8-sig',newline='') as f:
        return list(csv.DictReader(f))
def save(p,headers,values):
    with p.open('x',encoding='utf-8-sig',newline='') as f:
        writer=csv.writer(f)
        writer.writerow(headers.split())
        writer.writerows(values)
def person(f): return f['label'].startswith('疑似人')
def summarize(data):
    cycles={(r['ms'],r['sid'],r['seq']):r for r in data}
    return [len(cycles),sum(r['id']!='-1' for r in data),sum(map(person,data)),
            sum(r['live']=='2' for r in cycles.values()),sum(r['warning']=='2' for r in cycles.values())]

def duration(data):
    stop=max(int(r['ms']) for r in data)
    end=total=0
    for r in data:
        if r['live']=='2':
            t=int(r['ms'])
            total+=max(0,min(t+3000,stop)-max(t,end))
            end=min(t+3000,stop)
    return total

inventory=rows(root/'archive.csv')
sources=(root/'logs.txt').read_text(encoding='utf-8-sig').splitlines()
require(set(sources) <= {r['path'] for r in inventory},'unknown source')
known={r['hash'].lower() for r in inventory}
require(len(sources)==len(known) and known=={digest(Path(s)) for s in sources},'source set')
summary=[]
diffs=[]
directions=[]
timing=[]
versions={}
count=0
for i,path in enumerate(sources,1):
    sha=digest(Path(path))
    alias=[r for r in inventory if r['hash'].lower()==sha]
    name=Path(path).parent.name
    moving=all(r['moving']=='移动' for r in alias)
    paths=[root/d/(str(i)+'.csv') for d in ('old','new')]
    a,b=map(rows,paths)
    require(len(a)==len(b)>0,name+' row count')
    changes=0
    for x,y in zip(a,b):
        if x==y: continue
        require(moving,name+' unexpected changes outside of moving case')
        require(all(x[j]==y[j] for j in x.keys()-{'label','live','warning'}),name+' input or other selection')
        require(int(x['warning'])>=int(y['warning']) and int(x['live'])>=int(y['live']),name+' extra warning')
        if x['label']!=y['label']:
            require(person(x) and y['label']=='固定物',name+' invalid change')
            changes+=1
        diffs.append([i,x['ms'],x['sid'],x['seq'],x['id'],x['raw'],x['base'],x['label'],y['label'],
                      x['live'],y['live'],x['warning'],y['warning']])
    metrics=summarize(a)+summarize(b)[2:]
    summary.append([i,name,len(alias),*metrics,changes])
    versions[sha]={'old':digest(paths[0]),'candidate':digest(paths[1]),'rows':len(a),'changes':changes}
    if moving:
        count+=1
        timing.append([i,duration(a),duration(b)])
        for channel in ('1','2','3','4'):
            before,after=([r for r in fs if r['sid']==channel] for fs in (a,b))
            require(before and after,'missing lane on driving recording')
            directions.append([i,'前后左右'[int(channel)-1],*summarize(before),*summarize(after)[2:]])
require(count>0 and any(r[-1]>0 for r in summary),'missing driving comparison')
save(root/'汇总.csv','序号 记录 合并档案数 完整周期 目标观测 旧判人 旧即时人警 旧含延时 新判人 新即时人警 新含延时 分类变化',summary)
save(root/'行车分路.csv','序号 方向 完整周期 目标观测 旧判人 旧即时人警 旧含延时 新判人 新即时人警 新含延时',directions)
save(root/'四路合并.csv','序号 旧版人警覆盖毫秒 新版人警覆盖毫秒',timing)
save(root/'逐条变化.csv','序号 毫秒 方向 周期 目标 原始目标报文 基础分类 旧版 新版 旧即时 新即时 旧含延时 新含延时',diffs)
(root/'outputs.json').write_text(json.dumps(versions,indent=2),encoding='utf-8')
print('Comparison checks passed. Review unlabelled moving differences separately.')
print(len(sources),len(inventory),directions,timing)
