"""Receive an RSA envelope over SSH; plaintext credentials stay on the server."""
import argparse
import json
import subprocess

PREPARE = r'''
import base64,json,os,subprocess
from pathlib import Path
p=Path('/srv/magicvvu/magicvvu-starter/deploy/.jev-key-transfer.pem')
if p.exists(): raise RuntimeError('An unfinished Jev transfer exists')
subprocess.run(['openssl','genpkey','-algorithm','RSA','-pkeyopt','rsa_keygen_bits:2048','-out',str(p)],check=True,capture_output=True)
os.chmod(p,0o600)
public=subprocess.check_output(['openssl','pkey','-in',str(p),'-pubout','-outform','DER'],stderr=subprocess.DEVNULL)
print(json.dumps({'public_key_spki':base64.b64encode(public).decode(),'credential_returned':False}))
'''

INSTALL = r'''
import base64,json,os,subprocess
from pathlib import Path
p=Path('/srv/magicvvu/magicvvu-starter/deploy/.jev-key-transfer.pem')
cipher=base64.b64decode(CIPHERTEXT,validate=True)
assert len(cipher)==256
r=subprocess.run(['openssl','pkeyutl','-decrypt','-inkey',str(p),'-pkeyopt','rsa_padding_mode:oaep','-pkeyopt','rsa_oaep_md:sha256'],input=cipher,capture_output=True,check=True)
key=r.stdout.decode().strip()
assert key and key.isascii() and not any(c.isspace() or ord(c)<33 or ord(c)==127 for c in key) and len(key)<4096
target=p.parent/'.env.jev'
if target.exists(): raise RuntimeError('Jev configuration already exists; preserve it')
fd=os.open(target,os.O_WRONLY|os.O_CREAT|os.O_EXCL,0o600)
with os.fdopen(fd,'w') as f:f.write('TYPESAFE_API_KEY='+key+'\n')
p.unlink()
print(json.dumps({'configured':True,'key_stored_only_on_server':True,'services_restarted':False}))
'''


def run(stage, ciphertext=''):
    code = PREPARE if stage == 'prepare' else 'CIPHERTEXT='+repr(ciphertext)+'\n'+INSTALL
    proc = subprocess.run(['ssh','-o','BatchMode=yes','-o','ConnectTimeout=12','magicvvu','sudo -n python3 -'],
                          input=code.encode(),capture_output=True,timeout=45)
    if proc.returncode:
        raise SystemExit('Jev secure configuration failed; private diagnostics suppressed')
    return json.loads(proc.stdout)


if __name__ == '__main__':
    p=argparse.ArgumentParser()
    p.add_argument('stage', choices=['prepare','install'])
    p.add_argument('--ciphertext', default='')
    args=p.parse_args()
    print(json.dumps(run(args.stage,args.ciphertext)))
