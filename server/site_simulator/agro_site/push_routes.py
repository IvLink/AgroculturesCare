from uuid import UUID
from fastapi import APIRouter, HTTPException, Request
from pydantic import BaseModel, ConfigDict, Field
from .push_store import PushError


class Registration(BaseModel):
    model_config = ConfigDict(extra="forbid")
    fid: str = Field(pattern=r"^[A-Za-z0-9_-]{22}$")


class PairRequest(Registration):
    code: str = Field(default="", pattern=r"^(?:[A-Z2-7]{8})?$")
    installation_id: UUID


def push_router(clock):
    router = APIRouter(prefix="/api/v1/push")

    def secure(request):
        if request.url.scheme != "https" and (not request.client or request.client.host not in ("127.0.0.1", "::1")):
            raise HTTPException(403, {"code": "secure_transport_required"})

    def run(operation):
        try:
            return operation()
        except PushError as error:
            raise HTTPException(error.status, {"code": error.code}) from None

    def bearer(request):
        secure(request)
        value = request.headers.get("authorization", "")
        if not value.startswith("Bearer ") or len(value) > 256:
            raise HTTPException(401, {"code": "invalid_binding"})
        return value[7:]

    @router.get("/status")
    def status(request: Request):
        return {"configured": request.app.state.push_sender is not None}

    @router.post("/pair")
    def pair(body: PairRequest, request: Request):
        secure(request)
        if request.app.state.push_sender is None:
            raise HTTPException(503, {"code": "push_not_configured"})
        access = getattr(request.state, "site_access", None)
        if access is None:
            raise HTTPException(401, {"code": "site_access_required"})
        if str(body.installation_id) != access["installation_id"]:
            raise HTTPException(403, {"code": "zone_access_denied"})
        credential = bearer(request)
        run(lambda: request.app.state.push_store.register_access(access["installation_id"], access["zone_id"], credential, body.fid, clock()))
        with request.app.state.store.connect() as db:
            site = db.execute("SELECT value FROM settings WHERE name='site_id'").fetchone()[0]
        return {**access, "credential": credential, "site_id": site}

    @router.put("/registration")
    def register(body: Registration, request: Request):
        credential = bearer(request)
        access = getattr(request.state, "site_access", None)
        if access is None:
            raise HTTPException(401, {"code": "site_access_required"})
        run(lambda: request.app.state.push_store.register_access(access["installation_id"], access["zone_id"], credential, body.fid, clock()))
        return {"ok": True}

    @router.delete("/registration")
    def disable(request: Request):
        bearer(request)
        access = getattr(request.state, "site_access", None)
        if access is None:
            raise HTTPException(401, {"code": "site_access_required"})
        request.app.state.push_store.disable_access(access["installation_id"])
        return {"ok": True}

    return router
