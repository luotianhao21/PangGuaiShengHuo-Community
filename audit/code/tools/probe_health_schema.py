import os,sys,tempfile,json
REPO=os.path.abspath(".")
sys.path.insert(0, os.path.join(REPO,"server"))
w=tempfile.mkdtemp(prefix="hp-",dir=os.path.join(REPO,".work","code-auditor"))
os.environ.update({"PANGGUAI_ENV":"testing","PANGGUAI_DATA_DIR":os.path.join(w,"data"),"PANGGUAI_RELEASES_DIR":os.path.join(w,"rel"),"PANGGUAI_UPSTREAM_MODE":"disabled"})
from pangguai_server.app import create_app
from pangguai_server.config import Settings
from pangguai_server.upstream import DisabledUpstreamVerifier
c=create_app(Settings.from_env(),verifier=DisabledUpstreamVerifier()).test_client()
h=c.get("/api/v1/healthz"); u=c.get("/api/v1/app/update?version_code=0")
print(json.dumps({"healthz_status":h.status_code,"healthz_body_status":h.get_json().get("status"),"healthz_db":h.get_json().get("database"),"app_update_status":u.status_code,"app_update_error":(u.get_json() or {}).get("error",{}).get("code")},ensure_ascii=False))
