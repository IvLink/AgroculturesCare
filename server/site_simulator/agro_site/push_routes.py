from uuid import UUID
from fastapi import APIRouter, HTTPException, Request
from pydantic import BaseModel, ConfigDict, Field
from .push_store import PushError


class Registration(BaseModel):
    model_config = ConfigDict(extra="forbid")
    fid: str = Field(pattern=r"^[A-Za-z0-9_-]{22}$")


class PairRequest(Registration):
    code: str = Field(pattern=r"^[A-Z2-7]{8}$")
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
        return run(lambda: request.app.state.push_store.pair(body.code, str(body.installation_id), body.fid, clock()))

    @router.put("/registration")
    def register(body: Registration, request: Request):
        credential = bearer(request)
        run(lambda: request.app.state.push_store.update(credential, body.fid, clock()))
        return {"ok": True}

    @router.delete("/registration")
    def disable(request: Request):
        credential = bearer(request)
        run(lambda: request.app.state.push_store.disable(credential))
        return {"ok": True}

    return router
