from datetime import datetime, timezone
from fastapi import FastAPI
from fastapi.testclient import TestClient
from agro_site.access_routes import access_router, install_access_guard
from agro_site.access_store import SiteAccessStore
from agro_site.push_routes import push_router

BASE = datetime(2026, 10, 12, 12, tzinfo=timezone.utc)
IID = "7924971e-15f1-47d5-9f75-41211e684e39"


class AuthorizedTestClient(TestClient):
    """Explicitly authorized fixture; security tests use original TestClient."""
    def __init__(self, app, **kwargs):
        kwargs.setdefault("base_url", "https://testserver")
        super().__init__(app, **kwargs)

    def __enter__(self):
        client = super().__enter__()
        access = self.app.state.access_store
        binding = access.pair(access.create_code("zone-1", BASE), IID, BASE)
        client.headers["Authorization"] = f"Bearer {binding['credential']}"
        return client


def guarded_push_app(push, sender):
    app = FastAPI()
    install_access_guard(app)
    app.include_router(access_router(lambda: BASE))
    app.include_router(push_router(lambda: BASE))
    app.state.store = push.store
    app.state.access_store = SiteAccessStore(push.store)
    app.state.push_store, app.state.push_sender = push, sender
    return app
