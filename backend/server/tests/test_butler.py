"""Global summaries use household scope and group thresholds, including after recovery."""
from test_physical_inventory import state, add


def test_overview_uses_product_stock_instead_of_one_low_warning_per_object(state, monkeypatch):
    monkeypatch.setenv('P2_DIALOGUE_ENABLED', 'true')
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
    assert data['inventory_counts'] == [{'name': '苹果', 'unit': '个', 'count': 2}]
    assert data['scope']['user_id'] == str(ids['owner'])
    assert client.get(route, headers={**authentication, 'X-User-Id': str(ids['outsider'])}).status_code == 404


def test_overview_totals_cover_objects_beyond_the_detail_sample(state, monkeypatch):
    monkeypatch.setenv('P2_DIALOGUE_ENABLED', 'true')
    client, _, ids = state
    monkeypatch.setenv('BACKEND_TOOL_TOKEN', 'synthetic-butler-tool')
    for name, count in [('苹果', 5), ('苹果', 2), ('牛奶', 2)]:
        response, _ = add(client, ids, name=name, quantity=count, unit='个' if name == '苹果' else '盒')
        assert response.status_code == 201, response.text
    response = client.get('/internal/v1/v15/household-overview', headers={
        'Authorization': 'Bearer synthetic-butler-tool', 'X-User-Id': str(ids['owner']), 'X-Household-Id': str(ids['home'])})
    data = response.json()['data']
    assert data['total_count'] == 9 and len(data['inventory']) == 5
    assert {(row['name'], row['unit'], row['count']) for row in data['inventory_counts']} == {('苹果', '个', 7), ('牛奶', '盒', 2)}


def test_shopping_summary_covers_all_entries_and_preserves_units_and_scope(state, monkeypatch):
    from decimal import Decimal
    from app.models import ShoppingListItem
    monkeypatch.setenv('P2_DIALOGUE_ENABLED', 'true')
    monkeypatch.setenv('BACKEND_TOOL_TOKEN', 'synthetic-butler-tool')
    client, Session, ids = state
    with Session.begin() as db:
        for i in range(7):
            db.add(ShoppingListItem(shopping_list_id=ids['list'], name='苹果', quantity=Decimal(1), unit='盒' if i == 0 else '个'))
        db.add(ShoppingListItem(shopping_list_id=ids['other_list'], name='别的家庭', quantity=Decimal(99), unit='个'))
    data = client.get('/internal/v1/v15/household-overview', headers={
        'Authorization':'Bearer synthetic-butler-tool','X-User-Id':str(ids['owner']),'X-Household-Id':str(ids['home'])}).json()['data']
    assert data['pending_count'] == 7 and len(data['shopping']) == 5
    assert {(r['name'], r['unit'], Decimal(r['quantity']), r['entries']) for r in data['shopping_counts']} == {('苹果','个',Decimal(6),6), ('苹果','盒',Decimal(1),1)}
