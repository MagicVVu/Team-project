"""Global summaries use household scope and group thresholds, including after recovery."""
from test_physical_inventory import state, add


def test_overview_uses_product_stock_instead_of_one_low_warning_per_object(state, monkeypatch):
    client, _, ids = state
    monkeypatch.setenv('BACKEND_TOOL_TOKEN', 'synthetic-butler-tool')
    result, _ = add(client, ids, name='苹果', quantity=2, unit='个', minimum_quantity='3')
    assert result.status_code == 201, result.text
    authentication = {'Authorization': 'Bearer synthetic-butler-tool', 'X-User-Id': str(ids['owner']),
                      'X-Household-Id': str(ids['home'])}
    route = '/internal/v1/v15/household-overview'
    response = client.get(route, headers=authentication)
    assert response.status_code == 200, response.text
    data = response.json()['data']
    assert (data['total_count'], data['low_stock_count'], data['missing_date_count']) == (2, 1, 2)
    assert len(data['attention']) == 1
    assert data['scope']['user_id'] == str(ids['owner'])
    assert client.get(route, headers={**authentication, 'X-User-Id': str(ids['outsider'])}).status_code == 404
