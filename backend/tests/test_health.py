from fastapi.testclient import TestClient

from app.core.exceptions import ServiceNotReadyError
from app.main import app


def test_live_endpoint_returns_version_and_status() -> None:
    response = TestClient(app).get('/health/live', headers={'Accept-Language': 'en'})
    assert response.status_code == 200
    assert response.json()['status'] == 'live'


def test_health_endpoint_supports_arabic() -> None:
    response = TestClient(app).get('/health', headers={'Accept-Language': 'ar'})
    assert response.status_code == 200
    assert response.json()['message'] == 'الخدمة تعمل بشكل سليم'


def test_ready_endpoint_reports_dependencies(monkeypatch) -> None:
    async def ok() -> bool:
        return True

    import app.api.health as health
    monkeypatch.setattr(health, 'check_database', ok)
    monkeypatch.setattr(health, 'check_qdrant', ok)
    monkeypatch.setattr(health, 'check_redis', ok)
    response = TestClient(app).get('/health/ready')
    assert response.status_code == 200
    assert response.json()['dependencies'] == {'postgresql': 'ok', 'qdrant': 'ok', 'redis': 'ok'}


def test_ready_endpoint_returns_bilingual_503(monkeypatch) -> None:
    async def unavailable() -> bool:
        return False

    import app.api.health as health
    monkeypatch.setattr(health, 'check_database', unavailable)
    monkeypatch.setattr(health, 'check_qdrant', unavailable)
    monkeypatch.setattr(health, 'check_redis', unavailable)
    response = TestClient(app).get('/health/ready', headers={'Accept-Language': 'ar'})
    assert response.status_code == 503
    assert response.json()['message'] == 'الخدمة غير جاهزة'
