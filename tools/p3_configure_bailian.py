"""One-use RSA-OAEP transfer. Only the original server can decrypt the new key.

The browser returns ciphertext, never a credential. No plaintext key is written
or returned locally. Provider credentials are stored with mode 0600 on server.
"""
import argparse,json,subprocess

PREPARE = r'''
import base64,json,os,subprocess
from pathlib import Path
p=Path('/srv/magicvvu/magicvvu-starter/deploy/.p3-key-transfer.pem')
if p.exists(): raise RuntimeError('An unfinished transfer already exists')
subprocess.run(['openssl','genpkey','-algorithm','RSA','-pkeyopt','rsa_keygen_bits:2048','-out',str(p)],check=True,capture_output=True)
os.chmod(p,0o600)
public=subprocess.check_output(['openssl','pkey','-in',str(p),'-pubout','-outform','DER'],stderr=subprocess.DEVNULL)
print(json.dumps({'public_key_spki':base64.b64encode(public).decode(),'credential_returned':False}))
'''
INSTALL = r'''
import base64,json,os,subprocess
from pathlib import Path
p=Path('/srv/magicvvu/magicvvu-starter/deploy/.p3-key-transfer.pem')
cipher=base64.b64decode(CIPHERTEXT,validate=True)
assert len(cipher)==256
result=subprocess.run(['openssl','pkeyutl','-decrypt','-inkey',str(p),'-pkeyopt','rsa_padding_mode:oaep','-pkeyopt','rsa_oaep_md:sha256'],input=cipher,capture_output=True,check=True)
key=result.stdout.decode().strip()
assert key.startswith('sk-') and '\n' not in key and '\r' not in key and len(key)<256
config={'DASHSCOPE_API_KEY':key,'BAILIAN_BASE_URL':'https://dashscope.aliyuncs.com/compatible-mode/v1','BAILIAN_VISION_MODEL':'qwen3-vl-plus','BAILIAN_ASR_MODEL':'qwen-audio-3.1-asr-flash'}
target=p.parent/'.env.p3.media'
fd=os.open(target,os.O_WRONLY|os.O_CREAT|os.O_TRUNC,0o600)
os.fchmod(fd,0o600)
with os.fdopen(fd,'w') as f:
 for k,v in config.items(): f.write(k+'='+v+'\n')
p.unlink()
print(json.dumps({'configured':True,'key_stored_only_on_server':True,'services_restarted':False,'models':[config['BAILIAN_VISION_MODEL'],config['BAILIAN_ASR_MODEL']]}))
'''

def run(stage,ciphertext=''):
    source=PREPARE if stage=='prepare' else 'CIPHERTEXT='+repr(ciphertext)+'\n'+INSTALL
    result=subprocess.run(['ssh','-o','BatchMode=yes','-o','ConnectTimeout=12','magicvvu','sudo -n python3 -'],input=source.encode(),capture_output=True,timeout=45)
    if result.returncode: raise SystemExit('Secure server configuration failed; no credentials returned')
    return json.loads(result.stdout)

if __name__=='__main__':
    p=argparse.ArgumentParser();p.add_argument('stage',choices=['prepare','install']);p.add_argument('--ciphertext',default='');args=p.parse_args()
    print(json.dumps(run(args.stage,args.ciphertext)))
