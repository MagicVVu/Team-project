import os


def enabled(feature, household_id=None):
    if feature not in {'dialogue', 'work_plans', 'inline_confirmation'}:
        return False
    if os.getenv('P2_'+feature.upper()+'_ENABLED', 'true').lower() != 'true':
        return False
    allowed = {value.strip() for value in os.getenv('P2_HOUSEHOLD_ALLOWLIST', '').split(',') if value.strip()}
    return not allowed or household_id is not None and str(household_id) in allowed
