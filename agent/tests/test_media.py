"""Provider contracts with synthetic responses; these are not acoustic benchmarks."""
import asyncio
import base64
import json
import httpx
import pytest
from media.provider import MediaRequest, ProviderFailure, normalize, recognize


def test_visible_label_prefills_draft_date_but_volume_is_not_item_count():
    rows=normalize({'items':[{'name':'Milk','quantity':'250','unit':'ml','specification':'250ml',
        'expiry':'2026-12-20','date_candidates':['2026-02-30'], 'evidence':{'expiry':'EXP 2026-12-20'}}]})
    assert rows[0]['quantity']=='' and rows[0]['specification']=='250ml'
    assert rows[0]['expiry']=='2026-12-20' and rows[0]['date_candidates']==['2026-12-20']
    assert 'expiry' in rows[0]['review_fields'] and rows[0]['source']=='cloud_vision'


@pytest.mark.parametrize('evidence',['', 'MFG 2026-12-20','shelf life 12 months',
    'EXP 2026-12-21','EXP 2026-12-20 / EXP 2026-12-21'])
def test_unknown_production_or_conflicting_label_never_autofills_expiry(evidence):
    row=normalize({'items':[{'name':'Milk','expiry':'2026-12-20','evidence':{'expiry':evidence}}]})[0]
    assert row['expiry']==''
    assert row['date_candidates']==['2026-12-20']


@pytest.mark.parametrize('evidence',['有效期至：2026年12月20日','EXP: 2026/12/20','Best before 2026.12.20'])
def test_chinese_english_explicit_label_dates_fill_without_manual_retyping(evidence):
    row=normalize({'items':[{'name':'Milk','expiry':'2026-12-20','evidence':{'expiry':evidence}}]})[0]
    assert row['expiry']=='2026-12-20'


@pytest.mark.parametrize('specification',['green plastic bottle','KIA AFWAS LIQUIDE VAISSELLE','blue cap'])
def test_appearance_and_brand_are_not_prefilled_as_package_specifications(specification):
    row=normalize({'items':[{'name':'洗洁精','specification':specification}]})[0]
    assert row['specification']==''


@pytest.mark.parametrize('quantity',['NaN','Infinity','-1','0','1.5','10001','unknown'])
def test_invalid_counts_are_left_for_review(quantity):
    assert normalize({'items':[{'name':'苹果','quantity':quantity}]})[0]['quantity']==''


def test_one_targeted_format_repair_and_no_execution(monkeypatch):
    monkeypatch.setenv('DASHSCOPE_API_KEY','synthetic-media-key')
    monkeypatch.setenv('BAILIAN_BASE_URL','https://dashscope.aliyuncs.com/compatible-mode/v1')
    requests=[]
    def handler(request):
        requests.append(json.loads(request.content))
        content='not JSON' if len(requests)==1 else '```json\n{"items":[{"name":"苹果","quantity":"5","unit":"个"}]}\n```'
        return httpx.Response(200,json={'choices':[{'message':{'content':content}}],'usage':{'total_tokens':9}})
    body=MediaRequest(kind='image',mime='image/jpeg',data=base64.b64encode(b'fixture').decode())
    result=asyncio.run(recognize(body,transport=httpx.MockTransport(handler)))
    assert result['provider_calls']==2 and result['format_repaired']
    assert result['items'][0]['quantity']=='5' and 'candidate_id' not in result['items'][0]
    assert requests[0]['model']=='qwen3-vl-flash'


def test_auth_failure_does_not_enter_format_repair(monkeypatch):
    monkeypatch.setenv('DASHSCOPE_API_KEY','synthetic-media-key')
    monkeypatch.setenv('BAILIAN_BASE_URL','https://dashscope.aliyuncs.com/compatible-mode/v1')
    calls=[]
    def handler(request):
        calls.append(1); return httpx.Response(401,json={'error':'private provider detail'})
    with pytest.raises(ProviderFailure,match='MEDIA_PROVIDER_AUTH'):
        asyncio.run(recognize(MediaRequest(kind='audio',mime='audio/wav',data='Zml4dHVyZQ=='),transport=httpx.MockTransport(handler)))
    assert len(calls)==1


def test_asr_keeps_negation_correction_and_mixed_language(monkeypatch):
    monkeypatch.setenv('DASHSCOPE_API_KEY','synthetic-media-key')
    monkeypatch.setenv('BAILIAN_BASE_URL','https://dashscope.aliyuncs.com/compatible-mode/v1')
    def handler(request):
        payload=json.loads(request.content)
        assert 'language' not in payload['asr_options'] and not payload['asr_options']['enable_itn']
        return httpx.Response(200,json={'choices':[{'message':{'content':'不要买 milk，不是三个，是两个。'}}]})
    result=asyncio.run(recognize(MediaRequest(kind='audio',mime='audio/wav',data='Zml4dHVyZQ==',language='auto'),transport=httpx.MockTransport(handler)))
    assert result['transcript']=='不要买 milk，不是三个，是两个。' and result['items']==[]


def test_provider_host_is_not_arbitrary(monkeypatch):
    monkeypatch.setenv('DASHSCOPE_API_KEY','synthetic-media-key')
    monkeypatch.setenv('BAILIAN_BASE_URL','https://attacker.invalid/v1')
    with pytest.raises(ProviderFailure,match='MEDIA_PROVIDER_NOT_CONFIGURED'):
        asyncio.run(recognize(MediaRequest(kind='image',mime='image/jpeg',data='Zml4dHVyZQ==')))


def test_configured_current_asr_uses_documented_dashscope_protocol(monkeypatch):
    monkeypatch.setenv('DASHSCOPE_API_KEY','synthetic-media-key')
    monkeypatch.setenv('BAILIAN_BASE_URL','https://dashscope.aliyuncs.com/compatible-mode/v1')
    monkeypatch.setenv('BAILIAN_ASR_MODEL','qwen-audio-3.1-asr-flash')
    def handler(request):
        payload=json.loads(request.content)
        assert request.url.path=='/api/v1/services/aigc/multimodal-generation/generation'
        assert payload['parameters']=={'format':'wav','sample_rate':'16000','language_hints':['en']}
        assert payload['input']['messages'][0]['content'][0]['type']=='input_audio'
        return httpx.Response(200,json={'output':{'text':'Not three. Two cartons, please.'},'usage':{'duration':3}})
    result=asyncio.run(recognize(MediaRequest(kind='audio',mime='audio/wav',language='en',data='Zml4dHVyZQ=='),transport=httpx.MockTransport(handler)))
    assert result['transcript']=='Not three. Two cartons, please.' and result['provider_calls']==1


def test_native_asr_silence_is_a_retryable_speech_problem_not_service_outage(monkeypatch):
    monkeypatch.setenv('DASHSCOPE_API_KEY','synthetic-media-key')
    monkeypatch.setenv('BAILIAN_BASE_URL','https://dashscope.aliyuncs.com/compatible-mode/v1')
    monkeypatch.setenv('BAILIAN_ASR_MODEL','qwen-audio-3.1-asr-flash')
    calls=[]
    def handler(request):
        calls.append(1)
        return httpx.Response(400,json={'code':'CLIENT_ERROR','message':'ASR_RESPONSE_HAVE_NO_WORDS'})
    with pytest.raises(ProviderFailure,match='MEDIA_NO_SPEECH'):
        asyncio.run(recognize(MediaRequest(kind='audio',mime='audio/wav',data='Zml4dHVyZQ=='),transport=httpx.MockTransport(handler)))
    assert len(calls)==1
