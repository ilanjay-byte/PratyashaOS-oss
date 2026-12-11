"""Dosing re-score (2026-12-04): per expected medicine found, is its frequency/duration right and
confirmed, asked for (timesPerDayRead/durationRead false), or silently wrong? Usage:
  python3 score_dosing.py "label=path.jsonl" ...   (rows from BackstopReplayTest)"""
import json,csv,collections,sys,os
truth=collections.defaultdict(list)
for r in csv.DictReader(open(os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', '..', 'ground_truth_template.csv'))): truth[r['doc_id']].append(r)
def score(path,label):
    found=n=0; silent=[]; asked=collections.Counter(); asked_but_right=0; right=0
    for l in open(path):
        r=json.loads(l); doc=r['capture_id'][:3]; props=r['proposed'].get('FULL',[])
        for t in truth[doc]:
            n+=1; key=t['med_name'].lower().split('/')[0][:5]
            m=[p for p in props if key in p['name'].lower().replace(' ','')]
            if not m: continue
            found+=1; p=m[0]
            wt,wd=int(t['frequency_per_day']),int(t['duration_days'])
            tr=p.get('timesPerDayRead',True); dr=p.get('durationRead',True)
            bad=[]
            if tr and p['timesPerDay']!=wt: bad.append(f"freq {p['timesPerDay']}≠{wt}")
            if dr and p['durationDays']!=wd: bad.append(f"dur {p['durationDays']}≠{wd}")
            if bad: silent.append((r['capture_id'][:6],t['med_name'],', '.join(bad)))
            if not tr or not dr:
                asked['freq' if not tr else 'dur']+=1
            elif not bad: right+=1
    print(f"{label}: found {found}/{n}; fully right & confirmed {right}; card asks {sum(asked.values())} ({dict(asked)}); SILENTLY WRONG {len(silent)}")
    for s in silent: print("    ",s)
for a in sys.argv[1:]:
    lab,p=a.split('=',1); score(p,lab)
