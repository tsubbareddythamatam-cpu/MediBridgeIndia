#!/usr/bin/env python3
"""Build static site, taking the domain from Spring property files.
Environment: MEDIBRIDGE_ENVIRONMENT env var, else medibridge.environment in
application.properties. Domain: MEDIBRIDGE_DOMAIN env var, else
medibridge.domain in application-<env>.properties, else application.properties.
Replaces __MEDIBRIDGE_DOMAIN__ in static files and writes dist/.
Email addresses (care@medibridge-india.com) are intentionally untouched.
"""
import os, pathlib, re, shutil
root = pathlib.Path(__file__).resolve().parent.parent
res = root / "src/main/resources"
def props(path):
    d={}
    if path.exists():
        for line in path.read_text(encoding="utf-8-sig").splitlines():
            line=line.strip()
            if line and not line.startswith("#") and "=" in line:
                k,v=line.split("=",1); d[k.strip()]=v.strip()
    return d
base=props(res/"application.properties")
env=os.environ.get("MEDIBRIDGE_ENVIRONMENT") or re.sub(r"\$\{[^:}]+:([^}]*)\}",r"\1",base.get("medibridge.environment","prod"))
envprops=props(res/f"application-{env}.properties")
raw=os.environ.get("MEDIBRIDGE_DOMAIN") or envprops.get("medibridge.domain") or base.get("medibridge.domain","www.medibridge-india.com")
domain=re.sub(r"\$\{[^:}]+:([^}]*)\}",r"\1",raw)
src=res/"static"; dist=root/"dist"
if dist.exists(): shutil.rmtree(dist)
for p in src.rglob("*"):
    if p.is_dir(): continue
    out=dist/p.relative_to(src); out.parent.mkdir(parents=True,exist_ok=True)
    try:
        t=p.read_text(encoding="utf-8")
    except UnicodeDecodeError:
        shutil.copy2(p,out); continue
    t=t.replace("__MEDIBRIDGE_DOMAIN__",domain)
    # safety: any remaining website domain (not email) becomes environment domain
    t=re.sub(r"(?<!care@)(?<!@)https://(?:www\.)?medibridge-india\.com",f"https://{domain}",t)
    t=re.sub(r"https://(?:www\.)?medibridgeindia\.dpdns\.org",f"https://{domain}",t)
    out.write_text(t,encoding="utf-8")
if env != "prod":
    # Dev/staging must never be indexed (SEO is main domain only)
    (dist/"robots.txt").write_text("User-agent: *\nDisallow: /\n",encoding="utf-8")
print(f"Built dist/ for environment={env} domain={domain}")
