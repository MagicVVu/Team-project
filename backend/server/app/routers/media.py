"""Authenticated media uploads: bounded raw request bodies, never public URLs."""
from typing import Literal
from uuid import UUID
from fastapi import APIRouter, BackgroundTasks, Depends, Query, Request
from pydantic import BaseModel, Field
from sqlalchemy.orm import Session
from app.dependencies import Identity, get_db, get_identity
from app.services import media
from app.media_schemas import RecognitionResponse

router=APIRouter(prefix='/api/v1/households/{household_id}/recognitions',tags=['Media recognition'])


class Control(BaseModel):
    expected_revision: int = Field(ge=1)


@router.post('',status_code=202,response_model=RecognitionResponse,openapi_extra={'requestBody':{
    'required':True,'content':{mime:{'schema':{'type':'string','format':'binary'}}
        for mime in ['image/jpeg','image/png','audio/wav']}}})
async def create(household_id:UUID,request:Request,background:BackgroundTasks,
        request_id:str=Query(min_length=1,max_length=100,pattern=r'^[A-Za-z0-9._:-]+$'),
        kind:Literal['image','audio']=Query(),purpose:Literal['inventory','label','assistant']='inventory',
        locale:Literal['zh-CN','en']='zh-CN',language:Literal['auto','zh','en']='auto',consent:bool=False,
        identity:Identity=Depends(get_identity),db:Session=Depends(get_db)):
    row,path=await media.create(db,identity,household_id,request,request_id,kind,purpose,locale,language,consent)
    value=media.public(row)
    if path is not None: background.add_task(media.run,row.id,path)
    return value


@router.get('/by-request/{request_id}',response_model=RecognitionResponse)
def recover(household_id:UUID,request_id:str,identity:Identity=Depends(get_identity),db:Session=Depends(get_db)):
    value=media.public(media.get(db,identity,household_id,request_id=request_id)); db.rollback(); return value


@router.get('/{recognition_id}',response_model=RecognitionResponse)
def read(household_id:UUID,recognition_id:UUID,identity:Identity=Depends(get_identity),db:Session=Depends(get_db)):
    value=media.public(media.get(db,identity,household_id,recognition_id=recognition_id)); db.rollback(); return value


@router.post('/{recognition_id}/cancel',response_model=RecognitionResponse)
def cancel(household_id:UUID,recognition_id:UUID,body:Control,identity:Identity=Depends(get_identity),db:Session=Depends(get_db)):
    row=media.get(db,identity,household_id,recognition_id=recognition_id)
    if row.status=='cancelled': return media.public(row)
    if row.revision!=body.expected_revision: media.fail('MEDIA_REVISION_CONFLICT')
    row.status='cancelled'; row.result_json=None; row.error_code='MEDIA_CANCELLED'; row.revision+=1; row.updated_at=media.now()
    db.commit(); return media.public(row)
