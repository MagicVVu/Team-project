"""Small authorized connectivity probes. Never prints credentials or raw media."""
import argparse,base64,json,subprocess,wave

REMOTE=r'''
import base64,io,json,struct,time,urllib.request,urllib.error,wave,zlib
from pathlib import Path
cfg=dict(line.split('=',1) for line in Path('/srv/magicvvu/magicvvu-starter/deploy/.env.p3.media').read_text().splitlines() if '=' in line)
def chunk(name,data):return struct.pack('>I',len(data))+name+data+struct.pack('>I',zlib.crc32(name+data)&0xffffffff)
png=b'\x89PNG\r\n\x1a\n'+chunk(b'IHDR',struct.pack('>IIBBBBB',64,64,8,2,0,0,0))+chunk(b'IDAT',zlib.compress(b''.join(b'\0'+b'\xff\xff\xff'*64 for _ in range(64))))+chunk(b'IEND',b'')
out=io.BytesIO()
with wave.open(out,'wb') as w:
 w.setnchannels(1);w.setsampwidth(2);w.setframerate(16000);w.writeframes(b'\0\0'*8000)
vision={'model':cfg['BAILIAN_VISION_MODEL'],'messages':[{'role':'user','content':[{'type':'image_url','image_url':{'url':'data:image/png;base64,'+base64.b64encode(png).decode()}},{'type':'text','text':'Connectivity check only. Reply OK.'}]}],'max_tokens':8}
asr={'model':cfg['BAILIAN_ASR_MODEL'],'input':{'messages':[{'role':'user','content':[{'type':'input_audio','input_audio':{'data':'data:audio/wav;base64,'+base64.b64encode(out.getvalue()).decode()}}]}]},'parameters':{'format':'wav','sample_rate':'16000'}}
__P3_AUDIO_OVERRIDE__
result={}
for kind,url,body in [('vision',cfg['BAILIAN_BASE_URL']+'/chat/completions',vision),('asr','https://dashscope.aliyuncs.com/api/v1/services/aigc/multimodal-generation/generation',asr)]:
 start=time.monotonic()
 req=urllib.request.Request(url,data=json.dumps(body).encode(),headers={'Authorization':'Bearer '+cfg['DASHSCOPE_API_KEY'],'Content-Type':'application/json'})
 try:
  with urllib.request.urlopen(req,timeout=28) as response:
   value=json.load(response)
  result[kind]={'ok':True,'model':body['model'],'elapsed_ms':round((time.monotonic()-start)*1000),'usage':value.get('usage',{})}
  if kind=='asr':result[kind]['transcript']=str(value.get('output',{}).get('text',''))[:500]
 except urllib.error.HTTPError as error:
  try:value=json.loads(error.read(20000))
  except ValueError:value={}
  code=value.get('code') or value.get('error',{}).get('code') or 'PROVIDER_ERROR'
  message=value.get('message') or value.get('error',{}).get('message','')
  message=str(message).replace(cfg['DASHSCOPE_API_KEY'],'[REDACTED]')[:240]
  result[kind]={'ok':False,'http_status':error.code,'provider_code':str(code)[:80],'model':body['model'],'provider_message':message}
 except Exception:
  result[kind]={'ok':False,'provider_code':'CONNECTION_FAILED','model':body['model']}
result['passed']=all(x['ok'] for x in result.values())
result.update(credentials_logged=False,benchmark=False,inputs='generated blank image and silence; connectivity only')
print(json.dumps(result))
'''

if __name__=='__main__':
    parser=argparse.ArgumentParser()
    parser.add_argument('--synthetic-speech',help='16 kHz mono PCM16 WAV generated for connectivity only; not real-media acceptance')
    args=parser.parse_args()
    remote=REMOTE
    override=''
    if args.synthetic_speech:
        from pathlib import Path
        payload=Path(args.synthetic_speech).read_bytes()
        if len(payload)>1000000:raise SystemExit('Connectivity speech must be at most 1 MB')
        with wave.open(args.synthetic_speech,'rb') as audio:
            if (audio.getnchannels(),audio.getsampwidth(),audio.getframerate())!=(1,2,16000):
                raise SystemExit('Expected 16 kHz mono PCM16 WAV')
        encoded=base64.b64encode(payload).decode()
        override="asr['input']['messages'][0]['content'][0]['input_audio']['data']='data:audio/wav;base64,"+encoded+"'"
        remote=remote.replace('generated blank image and silence; connectivity only','generated blank image and synthetic speech; connectivity only')
    remote=remote.replace('__P3_AUDIO_OVERRIDE__',override)
    p=subprocess.run(['ssh','-o','BatchMode=yes','-o','ConnectTimeout=12','magicvvu','sudo -n python3 -'],input=remote.encode(),capture_output=True,timeout=75)
    if p.returncode:raise SystemExit('Provider preflight failed; credentials suppressed')
    from pathlib import Path
    report=Path(__file__).resolve().parents[1]/'docs/versions/V1.5-P3/validation'
    report.mkdir(parents=True,exist_ok=True)
    value=json.loads(p.stdout);(report/'provider-connectivity.json').write_text(json.dumps(value,indent=2)+'\n',encoding='utf-8')
    print(json.dumps(value))
