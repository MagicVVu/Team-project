"""Default activation, rollback and scoping remain independent of business permission."""
from uuid import uuid4

# Reuse the API suite's isolated database bootstrap, never production wiring.
from test_v09_execution import execution_state
from app.services import draft_execution, media, p2_flags, purchase_suggestions, v15_flags


def test_features_default_on_and_explicit_disable_wins(monkeypatch):
    for prefix, module, features in [
        ('V15_', v15_flags, ['advice', 'reminders', 'procurement']),
        ('P2_', p2_flags, ['dialogue', 'work_plans', 'inline_confirmation']),
    ]:
        monkeypatch.delenv(prefix+'HOUSEHOLD_ALLOWLIST', raising=False)
        for feature in features:
            key = prefix+feature.upper()+'_ENABLED'
            monkeypatch.delenv(key, raising=False)
            assert module.enabled(feature)
            monkeypatch.setenv(key, 'false')
            assert not module.enabled(feature)
        assert not module.enabled('not_a_feature')
    for action in ['OPEN', 'DISCARD']:
        key = 'MAGICVVU_'+action+'_EXECUTION'
        monkeypatch.delenv(key, raising=False)
        assert draft_execution.action_enabled(action)
        monkeypatch.setenv(key, 'false')
        assert not draft_execution.action_enabled(action)


def test_default_activation_preserves_family_rollout_isolation(monkeypatch):
    home, outsider = uuid4(), uuid4()
    for prefix, module, feature in [('V15_', v15_flags, 'advice'), ('P2_', p2_flags, 'work_plans')]:
        monkeypatch.delenv(prefix+feature.upper()+'_ENABLED', raising=False)
        monkeypatch.setenv(prefix+'HOUSEHOLD_ALLOWLIST', str(home))
        assert module.enabled(feature, home)
        assert not module.enabled(feature, outsider)
        assert not module.enabled(feature)


def test_cloud_defaults_and_explicit_outage_switch(monkeypatch):
    for key in ['P3_PHOTO_ENABLED', 'P3_VOICE_ENABLED', 'P3_CLOUD_CONFIGURED', 'P3_HOUSEHOLD_ALLOWLIST']:
        monkeypatch.delenv(key, raising=False)
    assert media.capabilities()['photo_cloud_enhancement']
    assert media.capabilities()['voice_cloud_transcription']
    assert media.capabilities()['photo_multiple_items']
    assert not media.enabled('unknown')
    monkeypatch.setenv('P3_CLOUD_CONFIGURED', 'false')
    assert not media.capabilities()['photo_cloud_enhancement']
    assert not media.capabilities()['voice_cloud_transcription']
    assert media.capabilities()['photo_recognition']


def test_default_purchase_policy_does_not_hide_invalid_override(monkeypatch, tmp_path):
    monkeypatch.delenv('V15_PROCUREMENT_POLICY_PATH', raising=False)
    monkeypatch.delenv('V15_PROCUREMENT_ENABLED', raising=False)
    monkeypatch.delenv('V15_HOUSEHOLD_ALLOWLIST', raising=False)
    policy = purchase_suggestions.load_policy()
    assert policy.categories == {'food', 'household'}
    assert policy.minimum_days_to_label == 3
    assert purchase_suggestions.enabled(uuid4())
    monkeypatch.setenv('V15_PROCUREMENT_POLICY_PATH', str(tmp_path/'missing.json'))
    assert not purchase_suggestions.enabled(uuid4())
