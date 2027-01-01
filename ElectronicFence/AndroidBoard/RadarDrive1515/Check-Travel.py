"""Audit every changed observation and reconstruct people-only timing from target bytes."""
from collections import Counter
import csv
import math
from pathlib import Path
import sys

root=Path(sys.argv[1])
def read(file):
    with file.open(encoding='utf-8-sig',newline='') as f:
        return list(csv.DictReader(f))

def check(condition,why):
    if not condition: raise ValueError(why)

def decode(f):
    b=bytes.fromhex(f['raw'])
    x=((b[2]&7)*256+b[3])/10-102.4
    y=(b[1]*32+(b[2]>>3))/10-500
    vx=((b[5]&63)*8+(b[6]>>5))*0.25-64
    vy=(b[4]*4+(b[5]>>6))*.25-128
    return tuple(round(z,2) for z in (x,y,vx,vy,b[6]&7,b[7]*.5-64))

def hit(f):
    return f['label'].startswith('疑似人') and math.hypot(*decode(f)[:2])<=5.00000001

def spans(records,stop):
    intervals=[]
    for f in records:
        start=int(f['ms'])
        end=min(stop,start+3000)
        if intervals and intervals[-1][1]>=start:
            intervals[-1][1]=end
        else:
            intervals.append([start,end])
    return intervals

def save(file,head,data):
    with (root/file).open('x',encoding='utf-8-sig',newline='') as stream:
        w=csv.writer(stream)
        w.writerow(head.split())
        w.writerows(data)

audit=[]
events=[]
intervals=[]
for s in read(root/'汇总.csv'):
    k=s['序号']
    old,new=[read(root/d/(k+'.csv')) for d in ('old','new')]
    check(len(old)==len(new)>0,'alignment')
    for x,y in zip(old,new):
        if x['label']==y['label']:continue
        fields=decode(x)
        check(x['base']==y['label']=='固定物' and x['label'].startswith('疑似人·') and
              fields[4]==0 and math.hypot(*fields[2:4])<0.3,'change to non-inherited or direct detection')
        audit.append([k,x['ms'],x['sid'],x['seq'],x['id'],*fields,x['label'],y['label']])
    for side,rows in [('旧',old),('新',new)]:
        inside=[r for r in rows if hit(r)]
        keys={(f['ms'],f['sid'],f['seq']) for f in inside}
        check(all(((r['ms'],r['sid'],r['seq']) in keys)==(r['live']=='2') for r in rows),'immediate alerts')
        stop=int(rows[-1]['ms'])
        for direction in ['全部','1','2','3','4']:
            selected=inside if direction=='全部' else [f for f in inside if f['sid']==direction]
            for a,b in spans(selected,stop):
                intervals.append([k,side,direction,a,b,b-a])
        for r in inside:
            events.append([k,side,r['ms'],r['sid'],r['seq'],r['id'],*decode(r),r['label']])
save('分类变化复核.csv','序号 毫秒 方向 周期 目标 横向米 纵向米 横速 纵速 动态标志 RCS 旧分类 新分类',audit)
save('报警区间.csv','序号 版本 方向 起始毫秒 结束毫秒 覆盖毫秒',intervals)
save('范围内命中.csv','序号 版本 毫秒 方向 周期 目标 横向米 纵向米 横速 纵速 动态标志 RCS 分类',events)
for t in read(root/'四路合并.csv'):
    for side in ['旧','新']:
        actual=sum(r[-1] for r in intervals if r[:3]==[t['序号'],side,'全部'])
        check(actual==int(t[side+'版人警覆盖毫秒']),'merged timing')
print('Historical label audit PASS',Counter(r[-2] for r in audit))
