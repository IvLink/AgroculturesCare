from uuid import UUID
from fastapi import APIRouter, HTTPException, Request
from pydantic import BaseModel, ConfigDict, Field
from starlette.responses import JSONResponse
from .access_store import AccessError


def secure_transport(request):
    return request.url.scheme == "https" or (request.client and request.client.host in ("127.0.0.1", "::1"))


class AccessPairRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")
    code: str = Field(pattern=r"^[A-Z2-7]{8}$")
    installation_id: UUID


def access_router(clock):
    router = APIRouter(prefix="/api/v1/access")

    @router.post("/pair")
    def pair(body: AccessPairRequest, request: Request):
        try:
            return request.app.state.access_store.pair(body.code, str(body.installation_id), clock())
        except AccessError as error:
            raise HTTPException(error.status, {"code": error.code}) from None

    return router


def install_access_guard(app, allow_simulator_control=False):
    @app.middleware("http")
    async def authorize(request, call_next):
        path = request.url.path.rstrip("/") or "/"
        if path in ("/docs", "/redoc", "/openapi.json") or (path == "/api/v1/simulator" and not allow_simulator_control):
            return JSONResponse({"detail": {"code": "not_found"}}, status_code=404, headers={"Cache-Control": "no-store"})
        if not (path == "/health" and request.method == "GET"):
            if not secure_transport(request):
                return JSONResponse({"detail": {"code": "secure_transport_required"}}, status_code=403, headers={"Cache-Control": "no-store"})
            if not (path == "/api/v1/access/pair" and request.method == "POST"):
                value = request.headers.get("authorization", "")
                try:
                    if not value.startswith("Bearer ") or not 40 <= len(value[7:]) <= 128:
                        raise AccessError("site_access_required", 401)
                    request.state.site_access = request.app.state.access_store.authorize(value[7:])
                    prefix = "/api/v1/zones/"
                    if path.startswith(prefix) and path[len(prefix):].split("/", 1)[0] != request.state.site_access["zone_id"]:
                        raise AccessError("zone_access_denied", 403)
                except AccessError as error:
                    return JSONResponse({"detail": {"code": error.code}}, status_code=error.status,
                                        headers={"WWW-Authenticate": "Bearer", "Cache-Control": "no-store"})
        response = await call_next(request)
        response.headers["Cache-Control"] = "no-store"
        return response
