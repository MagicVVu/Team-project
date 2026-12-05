"""Recoverable recognition jobs. This module has no inventory write capability."""
import asyncio
import base64
import hashlib
import io
import json
import os
from pathlib import Path
import tempfile
import time
from datetime import datetime, timezone, timedelta
from uuid import UUID, uuid4
import wave

import httpx
from fastapi import HTTPException
from sqlalchemy import select
from sqlalchemy.exc import IntegrityError
from app.database import SessionLocal
from app.media_models import Recognition
from app.models import HouseholdMember, User
from app.routers.households import membership_or_404

SLOTS = asyncio.Semaphore(2)
TERMINAL = {'completed', 'cancelled', 'failed', 'interrupted'}


def now():
    return datetime.now(timezone.utc)


def enabled(kind, household_id=None):
    if kind not in {'image', 'audio'}:
        return False
    value = os.getenv('P3_'+('PHOTO' if kind == 'image' else 'VOICE')+'_ENABLED','true').lower() == 'true'
    allowed = {x.strip() for x in os.getenv('P3_HOUSEHOLD_ALLOWLIST','').split(',') if x.strip()}
    return value and (not allowed or str(household_id) in allowed)


def cloud_ready():
    return os.getenv('P3_CLOUD_CONFIGURED','true').lower() == 'true'


def capabilities(household_id=None):
    return {'media_protocol':'recognition-1', 'photo_recognition':True, 'voice_input':True,
        'photo_cloud_enhancement':enabled('image', household_id) and cloud_ready(),
        'voice_cloud_transcription':enabled('audio', household_id) and cloud_ready(),
        'photo_multiple_items':enabled('image', household_id) and cloud_ready()}


def fail(code, status=409):
    raise HTTPException(status, {'code':code,'message':message(code,'zh-CN')})


def message(code, locale):
    pairs = {
        'MEDIA_PROVIDER_NOT_CONFIGURED':('联网识别暂未开启，可以继续修改本地结果。','Online recognition is not available. You can edit the local result.'),
        'MEDIA_DISABLED':('联网识别暂未开启，可以使用本地识别或手动填写。','Online recognition is unavailable. Use local recognition or type instead.'),
        'MEDIA_TOO_LARGE':('文件较大，请裁剪照片或缩短录音后重试。','The file is too large. Crop the photo or shorten the recording.'),
        'MEDIA_INVALID_INPUT':('无法读取这个文件，请重新拍摄或录音。','This file could not be read. Take another photo or recording.'),
        'MEDIA_PROVIDER_TIMEOUT':('这次联网识别没有完成，原有内容已保留，可以重试或继续填写。','Online recognition did not finish. Your details are preserved; retry or continue editing.'),
        'MEDIA_PROVIDER_FORMAT':('这次识别结果不完整，原有内容已保留，可以重试或继续填写。','The recognition result was incomplete. Retry or continue editing your preserved details.'),
        'MEDIA_PROVIDER_AUTH':('联网识别暂时不可用，可以继续使用本地结果。','Online recognition is temporarily unavailable. You can use the local result.'),
        'MEDIA_PROVIDER_UNAVAILABLE':('联网识别暂时不可用，可以稍后重试或继续填写。','Online recognition is temporarily unavailable. Retry later or continue editing.'),
        'MEDIA_BUSY':('前面的识别还在进行，请等一下，已有内容会保留。','Your earlier recognition is still running. Your details are preserved.'),
        'MEDIA_NO_SPEECH':('没有听清楚，可以重新说一次或直接输入。','No clear speech was detected. Try again or type instead.'),
        'MEDIA_INTERRUPTED':('上次识别已中断，内容已保留，点击重试后继续。','Recognition was interrupted. Retry when you are ready.'),
        'MEDIA_CANCELLED':('已取消识别，库存未发生变化。','Recognition cancelled. Inventory is unchanged.'),
        'MEDIA_REQUEST_CONFLICT':('这次请求的内容已变化，请保留当前编辑并重新识别。','This request has different content. Keep your edits and start a new recognition.'),
        'MEDIA_REVISION_CONFLICT':('识别结果已更新，请刷新后继续。','The recognition result changed. Refresh before continuing.'),
        'MEDIA_NOT_READY':('识别还没有完成，请稍后查看结果。','Recognition has not finished yet. Check the result shortly.'),
    }
    pair = pairs.get(code, ('暂时无法识别，可以继续手动填写。','Recognition is unavailable. You can continue manually.'))
    return pair[1 if locale == 'en' else 0]


def public(row):
    return {'id':str(row.id),'request_id':row.request_id,'revision':row.revision,'status':row.status,
        'kind':row.kind,'purpose':row.purpose,'locale':row.locale,
        'result':row.result_json, 'message':message(row.error_code,row.locale) if row.error_code else (
            ('Please review the recognized details.' if row.locale=='en' else '识别好了，请核对一下。') if row.status=='completed' else
            ('Recognizing…' if row.locale=='en' else '正在识别…')),
        'can_retry':row.status in {'failed','interrupted'}, 'inventory_written':False, 'shopping_written':False}


def get(db, identity, household_id, *, recognition_id=None, request_id=None):
    membership_or_404(db, household_id, identity.user.id)
    query = select(Recognition).where(Recognition.user_id==identity.user.id,Recognition.household_id==household_id)
    query = query.where(Recognition.id==recognition_id) if recognition_id else query.where(Recognition.request_id==request_id)
    row = db.scalar(query.with_for_update())
    if row is None:
        raise HTTPException(404, {'code':'MEDIA_NOT_FOUND','message':'Recognition not found'})
    stamp = row.updated_at.replace(tzinfo=timezone.utc) if row.updated_at.tzinfo is None else row.updated_at
    if row.status not in TERMINAL and stamp < now()-timedelta(seconds=100):
        row.status='interrupted'; row.error_code='MEDIA_INTERRUPTED'; row.revision+=1; row.updated_at=now()
        db.commit()
    return row


def root():
    folder = Path(os.getenv('MEDIA_TEMP_DIR', str(Path(tempfile.gettempdir())/'mewstow-media')))
    folder.mkdir(parents=True,exist_ok=True,mode=0o700)
    return folder


def cleanup():
    for file in root().glob('media-*.bin'):
        try:
            if not file.is_symlink() and file.stat().st_mtime < time.time()-3540:
                file.unlink(missing_ok=True)
        except OSError:
            pass


def install_cleanup(app):
    """Clean crash leftovers without replaying recognition or model requests."""
    @app.on_event('startup')
    async def start_media_cleanup():
        async def sweep():
            while True:
                await asyncio.to_thread(cleanup)
                await asyncio.sleep(30)
        app.state.media_cleanup=asyncio.create_task(sweep())

    @app.on_event('shutdown')
    async def stop_media_cleanup():
        import contextlib
        task=getattr(app.state,'media_cleanup',None)
        if task:
            task.cancel()
            with contextlib.suppress(asyncio.CancelledError): await task


def validate_file(path, kind, mime):
    try:
        if kind=='image':
            from PIL import Image
            with Image.open(path) as image:
                if image.width*image.height > 24_000_000 or max(image.size)>8192 or image.format not in {'JPEG','PNG'}:
                    fail('MEDIA_INVALID_INPUT',422)
                expected = 'image/jpeg' if image.format=='JPEG' else 'image/png'
                if expected != mime: fail('MEDIA_INVALID_INPUT',422)
                image.verify()
        else:
            if mime!='audio/wav': fail('MEDIA_INVALID_INPUT',422)
            with wave.open(str(path),'rb') as audio:
                if audio.getnchannels()!=1 or audio.getsampwidth()!=2 or audio.getframerate()!=16000 or not 0<audio.getnframes()/16000<=60:
                    fail('MEDIA_INVALID_INPUT',422)
                if len(audio.readframes(audio.getnframes())) != audio.getnframes()*2:
                    fail('MEDIA_INVALID_INPUT',422)
    except HTTPException:
        raise
    except Exception:
        fail('MEDIA_INVALID_INPUT',422)


async def create(db, identity, household_id, request, request_id, kind, purpose, locale, language, consent):
    membership_or_404(db, household_id, identity.user.id)
    if not consent: fail('MEDIA_CONSENT_REQUIRED',422)
    if not enabled(kind,household_id): fail('MEDIA_DISABLED',503)
    if not cloud_ready(): fail('MEDIA_PROVIDER_NOT_CONFIGURED',503)
    db.rollback()  # Authentication/authorization locks never span media uploads.
    cleanup()
    path=root()/('media-'+uuid4().hex+'.bin')
    mime=request.headers.get('content-type','').split(';')[0].strip().lower()
    limit=8*1024*1024 if kind=='image' else 2*1024*1024
    digest=hashlib.sha256(json.dumps([kind,purpose,locale,language,mime],separators=(',',':')).encode())
    total=0
    try:
        with path.open('xb') as file:
            os.chmod(path,0o600)
            async for chunk in request.stream():
                total+=len(chunk)
                if total>limit: fail('MEDIA_TOO_LARGE',413)
                digest.update(chunk); file.write(chunk)
        validate_file(path,kind,mime)
        membership_or_404(db,household_id,identity.user.id)
        old=db.scalar(select(Recognition).where(Recognition.user_id==identity.user.id,
            Recognition.household_id==household_id,Recognition.request_id==request_id))
        if old:
            if old.fingerprint!=digest.hexdigest(): fail('MEDIA_REQUEST_CONFLICT')
            return old,None
        db.scalar(select(User).where(User.id==identity.user.id).with_for_update())
        active=db.scalars(select(Recognition.id).where(Recognition.user_id==identity.user.id, Recognition.status.in_(['queued','running']), Recognition.updated_at>now()-timedelta(seconds=100))).all()
        if len(active)>=2: fail('MEDIA_BUSY',429)
        row=Recognition(id=uuid4(),user_id=identity.user.id,household_id=household_id,request_id=request_id,
            fingerprint=digest.hexdigest(),kind=kind,purpose=purpose,locale=locale,language=language,mime=mime,
            status='queued',revision=1,updated_at=now())
        db.add(row)
        try:
            db.commit()
        except IntegrityError:
            db.rollback()
            old=get(db,identity,household_id,request_id=request_id)
            if old.fingerprint!=digest.hexdigest(): fail('MEDIA_REQUEST_CONFLICT')
            return old,None
        saved=path; path=None
        return row,saved
    finally:
        if path is not None: path.unlink(missing_ok=True)


async def call_provider(row, data):
    url=os.getenv('AI_SERVICE_URL','http://agent:8000').rstrip('/')
    # Match the existing gateway's endpoint configuration.
    url=os.getenv('AI_AGENT_BASE_URL',url).rstrip('/')
    async with httpx.AsyncClient(timeout=26,follow_redirects=False) as client:
        response=await client.post(url+'/media/recognize',headers={
            'Authorization':'Bearer '+os.getenv('AI_SERVICE_TOKEN',''),
            'X-User-Id':str(row.user_id),'X-Household-Id':str(row.household_id)},
            json={'kind':row.kind,'purpose':row.purpose,'locale':row.locale,'language':row.language,'mime':row.mime,'data':data})
    if response.status_code!=200:
        code='MEDIA_PROVIDER_UNAVAILABLE'
        try: code=response.json().get('detail',{}).get('code',code)
        except (ValueError,AttributeError): pass
        raise HTTPException(503,{'code':code})
    return response.json()


async def run(recognition_id, path):
    try:
        async with SLOTS:
            with SessionLocal() as db:
                row=db.scalar(select(Recognition).where(Recognition.id==recognition_id).with_for_update())
                if not row or row.status!='queued': return
                user=db.get(User,row.user_id)
                member=db.scalar(select(HouseholdMember).where(HouseholdMember.household_id==row.household_id,
                    HouseholdMember.user_id==row.user_id))
                if not user or not user.is_active or not member:
                    row.status='cancelled'; row.error_code='MEDIA_CANCELLED'; row.revision+=1; db.commit(); return
                row.status='running'; row.updated_at=now(); db.commit(); db.refresh(row)
                # Detached immutable request fields; no DB locks held over network.
                db.expunge(row)
                db.rollback()
                data=base64.b64encode(path.read_bytes()).decode()
                error=None; result=None
                started=time.monotonic()
                try:
                    result=await call_provider(row,data)
                    if not isinstance(result,dict) or not isinstance(result.get('items'),list): raise ValueError()
                    for item in result['items']:
                        item['candidate_id']=str(uuid4())
                    if len(result['items'])>30: raise ValueError()
                    result['elapsed_ms']=round((time.monotonic()-started)*1000)
                    from app.media_schemas import Result
                    result=Result.model_validate(result).model_dump(mode='json')
                except HTTPException as failure:
                    error=failure.detail.get('code','MEDIA_PROVIDER_UNAVAILABLE')
                except (httpx.HTTPError,TimeoutError): error='MEDIA_PROVIDER_TIMEOUT'
                except (ValueError,TypeError,KeyError): error='MEDIA_PROVIDER_FORMAT'
                db.rollback()
                current=db.scalar(select(Recognition).where(Recognition.id==recognition_id).with_for_update())
                member=db.scalar(select(HouseholdMember).where(HouseholdMember.household_id==row.household_id,
                    HouseholdMember.user_id==row.user_id))
                if current and current.status=='running':
                    current.revision+=1; current.updated_at=now()
                    if not member: current.status='cancelled'; current.error_code='MEDIA_CANCELLED'
                    else:
                        current.status='failed' if error else 'completed'; current.error_code=error
                        current.result_json=result if not error else None
                    db.commit()
    except asyncio.CancelledError:
        # A killed worker is recovered as interrupted, never automatically rerun.
        raise
    finally:
        path.unlink(missing_ok=True)


def observation(db, identity, household_id, reference):
    row=get(db,identity,household_id,recognition_id=reference.recognition_id)
    if row.revision!=reference.revision: fail('MEDIA_REVISION_CONFLICT')
    if row.status!='completed': fail('MEDIA_NOT_READY')
    ordered=[str(x) for x in reference.candidate_ids]
    selected=set(ordered)
    items=(row.result_json or {}).get('items',[])
    if len(ordered)!=len(selected) or selected-set(x['candidate_id'] for x in items): fail('MEDIA_INVALID_INPUT',422)
    indexed={x['candidate_id']:x for x in items}
    chosen=[indexed[key] for key in ordered] if ordered else items
    return {'recognition_id':str(row.id),'revision':row.revision,'kind':row.kind,
        'items':[compact_candidate(x) for x in chosen],
        'transcript':(row.result_json or {}).get('transcript','')[:8000],
        'authority':'unverified_observation_not_inventory','inventory_written':False}


def compact_candidate(item):
    """Keep item identity and review data; raw OCR/evidence stays in the result card."""
    keys=('candidate_id','name','quantity','unit','specification','category','expiry',
          'production_date','date_candidates','review_fields','source')
    return {key:item[key] for key in keys if key in item}
