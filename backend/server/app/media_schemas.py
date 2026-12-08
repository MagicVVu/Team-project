"""Public recognition-1 contract; candidates are not inventory identities."""
from typing import Literal
from uuid import UUID
from datetime import date
from pydantic import BaseModel,Field


class Candidate(BaseModel):
    candidate_id:UUID
    name:str=Field(min_length=1,max_length=80)
    quantity:str=''
    unit:str=''
    specification:str=''
    category:Literal['food','household','medicine','other']='other'
    expiry:date|Literal['']=''
    production_date:str=''
    date_candidates:list[str]=Field(default_factory=list)
    evidence:dict[str,str]=Field(default_factory=dict)
    source:Literal['cloud_vision']='cloud_vision'
    review_fields:list[str]=Field(default_factory=list)


class Result(BaseModel):
    items:list[Candidate]=Field(default_factory=list,max_length=30)
    transcript:str=''
    provider_calls:int=0
    format_repaired:bool=False
    usage:dict=Field(default_factory=dict)
    model:str=''
    elapsed_ms:int=0


class RecognitionResponse(BaseModel):
    id:UUID
    request_id:str
    revision:int
    status:Literal['queued','running','completed','cancelled','failed','interrupted']
    kind:Literal['image','audio']
    purpose:Literal['inventory','label','assistant']
    locale:Literal['zh-CN','en']
    result:Result|None=None
    message:str
    can_retry:bool
    inventory_written:Literal[False]=False
    shopping_written:Literal[False]=False
