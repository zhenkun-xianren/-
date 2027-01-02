"""Feed original frames through the Android Java core and a local desktop ORT CPU session."""
from pathlib import Path
import subprocess, json, struct, argparse
import cv2, numpy as np, onnxruntime as ort
arg=argparse.ArgumentParser()
arg.add_argument("replay",type=Path)
arg.add_argument("model",type=Path)
arg.add_argument("output",type=Path)
a=arg.parse_args()
base=a.replay.resolve()
out=a.output.resolve()
out.mkdir(exist_ok=True,parents=True)
here=Path(__file__).resolve().parent
core=here.parent/'app/src/main/java/com/sr71/camerabench'
subprocess.run(['javac','-encoding','UTF-8','-d',str(out),*[str(core/(f+'.java')) for f in ('Yolo','Presence','Review','Box','Profile','DistanceReading')],str(core.parent/'link/DistanceWire.java'),str(core.parent/'link/CalState.java'),str(here/'Parity.java')],check=True)
def load(name):
    return json.loads((base/name).read_text(encoding='utf-8-sig'))
cal=load('calibration.json')
manifest=load('field.json')
samples=load('samples.json')
assert cal['context']==samples['context']
ref=json.loads(subprocess.check_output(['node','-e',"""
const d=require('./src/load-samples')('.'),p=require('./src/calibration').decode(d.context,require('./calibration.json')),P=require('./src/presence');
console.log(JSON.stringify(d.clips.map(c=>P.series(c,p,d.fps).map((s,j)=>[s.wide,...s.people.map((q,k)=>[...c.frames[j][1][k],c.personReview?.[j]?.[k]||'-',q.wide])]))));
"""],cwd=base))
opt=ort.SessionOptions()
opt.intra_op_num_threads=3
opt.inter_op_num_threads=1
opt.add_session_config_entry("session.intra_op.allow_spinning","0")
session=ort.InferenceSession(str(a.model),opt,providers=['CPUExecutionProvider'])
key=session.get_inputs()[0].name
cv2.setNumThreads(1)
x=np.full((416,416,3),114,dtype=np.uint8)
proc=subprocess.Popen(['java','-cp',str(out),'com.sr71.camerabench.Parity'],stdin=subprocess.PIPE,stdout=subprocess.PIPE)
def send(fmt,*values):
    proc.stdin.write(struct.pack('>'+fmt,*values))
for p in cal['points']:send('dd',p['d'],p['y'])
line=cal.get('transverse')
send('?',bool(line))
if line:send('6d',line['depth'],line['center'],line['left']['x'],line['left']['offset'],line['right']['x'],line['right']['offset'])
assert len(manifest['clips'])==len(samples['clips'])
send('i',len(ref))
def parse(line):
    signal,*rest=line.split()
    fields=[]
    for v in rest:
        items=v.split(',')
        fields.append([*map(int,items[:4]),float(items[4]),*items[5:]])
    return [signal,*fields]
results=[]
for i,item in enumerate(manifest['clips']):
    clip=samples['clips'][i]
    cap=cv2.VideoCapture(str(base/item['path']))
    assert cap.isOpened()
    start=item['start']
    cap.set(cv2.CAP_PROP_POS_MSEC,max(start-.5,0)*1000)
    send('d?i',samples['fps'],not clip.get('poseUncertain'),len(clip['frames']))
    for j,(t,boxes) in enumerate(clip['frames']):
        while True:
            ok,img=cap.read()
            assert ok
            at=cap.get(cv2.CAP_PROP_POS_MSEC)/1000
            if at+.008>=start+j/samples['fps']:break
        assert abs(at-t)<.0011,(t,at)
        if img.shape!=(432,768,3):img=cv2.resize(img,(768,432))
        send('di',t,len(boxes))
        for b in boxes:send('4id',*b)
        proc.stdin.write(img.tobytes())
        proc.stdin.flush()
        x[:234]=np.frombuffer(proc.stdout.read(416*234*3),dtype='uint8').reshape(234,416,3)
        delta=cv2.absdiff(x[:234],cv2.resize(cv2.resize(img,(640,360)),(416,234))[:,:,::-1]).max()
        z=session.run(None,{key:x.transpose(2,0,1)[None].astype('float32')/255})[0][0]
        # Only transfer non-background candidates. The Java decoder still applies its own threshold and NMS.
        z=z[:,z[4:].max(axis=0)>=.30]
        send('i',z.shape[1])
        proc.stdin.write(z.astype('>f4').tobytes());proc.stdin.flush()
        raw,pred,reading=proc.stdout.readline().decode().strip().split('|')
        state,dm,partial=reading.split()
        assert (30<=int(dm)<=60 if state=='VALUE' else int(dm)==0)
        results.append(dict(clip=i,frame=j,reference=ref[i][j],raw=parse(raw),pred=parse(pred),
                            state=state,dm=int(dm),partial=int(partial),resize=int(delta)))
    cap.release()
    print('clip',i+1,'frames',len(clip['frames']),flush=True)
proc.stdin.close()
assert proc.wait()==0
(out/'rows.local.json').write_text(json.dumps(results),encoding='utf8')
for key in ('raw','pred'):
    print(key,'total',len(results),'wide matches',sum(r[key][0]==r['reference'][0] for r in results),
          'all fields match',sum(r[key]==r['reference'] for r in results))
print('max resize delta',max(r['resize'] for r in results))
if any(r['raw']!=r['reference'] or r['pred'][0]!=r['reference'][0] for r in results):
    raise SystemExit("Investigate replay differences in local report")
