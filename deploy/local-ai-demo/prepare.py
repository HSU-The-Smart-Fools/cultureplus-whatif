"""Backend-owned local deployment metadata tool. Never alters AI files or approves a REAL model."""
import argparse, pathlib, json, hashlib, secrets, pandas as pd
from datetime import datetime, date, timedelta
from zoneinfo import ZoneInfo
import calendar
p=argparse.ArgumentParser();p.add_argument('--ai',default='/ai');p.add_argument('--expected',default='/evidence/inventory.json');p.add_argument('--out',default='/private');a=p.parse_args()
root=pathlib.Path(a.ai);out=pathlib.Path(a.out);out.mkdir(parents=True,exist_ok=True)
if any(out.iterdir()):raise RuntimeError('Use a new empty private instance directory')
raw=pathlib.Path(a.expected).read_bytes();inv=json.loads(raw)
for f in inv['files']:
 rel=f['path'].removeprefix('ai/prototype/');target=(root/rel).resolve()
 if not target.is_relative_to(root.resolve()) or hashlib.sha256(target.read_bytes()).hexdigest()!=f['sha256']:raise RuntimeError('Artifact integrity mismatch')
keys={'FAC_SEMA_SEOSOMUN_MAIN':'SeMA_서소문본관','FAC_SEMA_BUKSEOUL':'SeMA_북서울미술관','FAC_SEMA_NAMSEOUL':'SeMA_남서울미술관','FAC_SEMA_ARCHIVE':'SeMA_미술아카이브','FAC_SEMA_NJP_MEMORIAL':'SeMA_백남준기념관','FAC_SEMA_PHOTO':'SeMA_사진미술관','FAC_NMK':'NMK_국립중앙박물관'}
fd=pd.read_parquet(root/'assets/data/facility_daily.parquet');fd['date']=pd.to_datetime(fd.date);z=fd[fd.date.dt.year==2025].assign(dow=lambda x:x.date.dt.weekday,zero=lambda x:x.visitors==0)
days=['MONDAY','TUESDAY','WEDNESDAY','THURSDAY','FRIDAY','SATURDAY','SUNDAY'];closed={f:set(g.groupby('dow').zero.mean().loc[lambda s:s>=0.8].index) for f,g in z.groupby('facility')}
nonce=secrets.token_hex(6);password=secrets.token_hex(32);marker=secrets.token_hex(32)
today=datetime.now(ZoneInfo('Asia/Seoul')).date()
last=min(date(today.year+1,today.month,min(today.day,calendar.monthrange(today.year+1,today.month)[1])),date(2028,12,31))
policy={'format':'cultureplus-unverified-demo-1','inventory_sha256':hashlib.sha256(raw).hexdigest(),'model_sha256':hashlib.sha256((root/'assets/models/models.pkl').read_bytes()).hexdigest(),'closure_method':'PROTOTYPE_2025_ZERO_VISITOR_GE_80_PERCENT','test_window_first':(today+timedelta(days=1)).isoformat(),'test_window_last':last.isoformat(),'max_program_days':182,'forecast_accuracy_verified':False,'facilities':[{'facility_id':k,'model_facility_key':v,'closed_weekdays':[days[n] for n in sorted(closed[v])]} for k,v in keys.items()]}
(out/'inventory.json').write_bytes(raw);(out/'policy.json').write_text(json.dumps(policy,ensure_ascii=False,indent=2),encoding='utf-8')
(out/'db_password').write_text(password,encoding='ascii');(out/'db_marker').write_text(marker,encoding='ascii');(out/'http_password').write_text(secrets.token_urlsafe(32),encoding='ascii')
(out/'init-guard.sql').write_text("CREATE SCHEMA demo_guard; CREATE TABLE demo_guard.instance(token text NOT NULL); INSERT INTO demo_guard.instance VALUES ('"+marker+"');",encoding='ascii')
(out/'instance.json').write_text(json.dumps({'id':nonce,'db':'cp_demo_'+nonce,'http_user':'demo','mode':'UNVERIFIED_DEMO_ONLY'}),encoding='utf-8')
print(json.dumps({'prepared':True,'instance':nonce,'facilities':len(keys),'unverified':True}))
