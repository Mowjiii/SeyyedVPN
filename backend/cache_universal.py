"""Refresh the bot's last known good stable Universal APK, independently of polling."""
import hashlib,json,os,re,subprocess,tempfile,urllib.request
from pathlib import Path

root=Path('/var/cache/sv-testbot')
root.mkdir(exist_ok=True,mode=0o755)
meta=root/'latest.json'
repo='Mowjiii/SeyyedVPN'
with urllib.request.urlopen(f'https://api.github.com/repos/{repo}/releases/latest',timeout=15) as response:
    release=json.load(response)
if release['prerelease'] or release['draft']:
    raise ValueError('Not a stable release')
asset,=[a for a in release['assets'] if re.fullmatch(r'SeyyedVPN-Android-universal-v[0-9.]+-code\d+\.apk',a['name'])]
url=asset['browser_download_url']
digest=asset['digest'].removeprefix('sha256:')
if not re.fullmatch('[a-f0-9]{64}',digest) or not url.startswith(f'https://github.com/{repo}/releases/download/'):
    raise ValueError('Missing signed release metadata')
path=root/asset['name']
def matches(file):
    if not file.exists() or file.stat().st_size!=asset['size']:return False
    with file.open('rb') as f:
        h=hashlib.sha256()
        for chunk in iter(lambda:f.read(1024*1024),b''):h.update(chunk)
    return h.hexdigest()==digest
with tempfile.TemporaryDirectory(dir=root) as tmp:
    if not matches(path):
        part=Path(tmp)/path.name
        subprocess.run(['curl','-fsSL','--proto','=https','--retry','2','--max-time','350','-o',str(part),url],check=True)
        if not matches(part):raise ValueError('Universal checksum mismatch')
        part.chmod(0o644)
        part.replace(path)
    data=dict(url=url,name=path.name,size=path.stat().st_size,sha256=digest)
    new=Path(tmp)/meta.name
    new.write_text(json.dumps(data))
    new.chmod(0o644)
    new.replace(meta)
    print(path.name,path.stat().st_size,digest[:12])
