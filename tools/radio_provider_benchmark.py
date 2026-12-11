import json,time,urllib.parse as u,urllib.request as req,urllib.error as err,unicodedata,statistics
from concurrent.futures import ThreadPoolExecutor
SEEDS=[
 ("Chapa C","Llorarás Por Mi","ARG990900191","regueton romantico"),
 ("Cutting Crew","(I Just) Died In Your Arms","GBAAA8600046","pop rock 80s"),
 ("Romeo Santos","Hilito","USSD11300466","bachata"),
 ("Flex","Entre Mis Brazos","","regueton romantico"),
 ("Eddie Santiago","Mía","","salsa romantica"),
 ("Los Shapis","Chofercito","","chicha"),
]
UA="BitChord-DJ-RadioBenchmark/1.0 (https://github.com/mvp-god/BitLossles-DJ)"
def key(s): return ''.join(c for c in unicodedata.normalize("NFKD",str(s or "")).casefold() if c.isalnum())
def call(base,params=None,body=None):
    url=base+("?" + u.urlencode(params) if params else "")
    request=req.Request(url,data=json.dumps(body).encode() if body is not None else None,headers={"User-Agent":UA,"Accept":"application/json","Content-Type":"application/json"})
    start=time.monotonic()
    try:
        with req.urlopen(request,timeout=25) as response:
            raw=response.read(4_000_001)
            if len(raw)>4_000_000: raise ValueError("Response exceeds bound")
            return {"http":response.status,"ms":round(1000*(time.monotonic()-start))},json.loads(raw)
    except err.HTTPError as e:
        return {"http":e.code,"ms":round(1000*(time.monotonic()-start)),"retry_after":e.headers.get("Retry-After")},None
    except Exception as e:
        return {"error":str(e),"ms":round(1000*(time.monotonic()-start))},None
def soundalike():
    report=[]
    for artist,title,isrc,genre in SEEDS:
        for mode,k in (("main",20),("main",50),("listeners",50),("best",50)):
            # Name-only input mirrors Android; compare an ISRC lookup separately only if needed.
            params={"artist":artist,"title":title,"k":k,"lang":"same","list":mode,"platform":"spotify"}
            meta,data=call("https://soundalike.yassin.app/api/mobile/similar",params)
            row=dict(meta,provider="soundalike",seed=title,artist=artist,expected_genre=genre,requested_mode=mode,k=k)
            if isinstance(data,dict):
                e=data.get("engine") or {}; q=data.get("query") or {}
                tracks=[{k:t.get(k) for k in ("title","artist","isrc","match","basis")} for t in (data.get("results") or []) if isinstance(t,dict)]
                actual_artist=e.get("matched_artist") or q.get("artist")
                actual_title=e.get("matched_title") or q.get("title")
                ids=[key(t.get("isrc")) or key(t.get("artist"))+"|"+key(t.get("title")) for t in tracks]
                row.update(ok=data.get("ok"),served=e.get("list"),matched_artist=actual_artist,matched_title=actual_title,exact_name=key(artist)==key(actual_artist) and key(title)==key(actual_title),count=len(tracks),unique=len(set(ids)),tracks=tracks)
                row["valid"]=bool(row["ok"] and row["exact_name"] and row["served"]==mode and tracks)
            report.append(row)
            print("BENCH "+json.dumps(row,ensure_ascii=False),flush=True)
            if meta.get("http") in (429,503): return report
            time.sleep(6)
    return report
def listenbrainz():
    report=[]
    for artist,title,isrc,genre in SEEDS:
        # Resolve exact recording via public MusicBrainz search, not authenticated lookup.
        query='isrc:'+isrc if isrc else 'recording:"'+title+'" AND artist:"'+artist+'"'
        meta,data=call("https://musicbrainz.org/ws/2/recording",{"query":query,"fmt":"json","limit":10})
        row=dict(meta,provider="listenbrainz-artist-radio",seed=title,artist=artist,expected_genre=genre,lookup_ms=meta["ms"])
        matched=None
        for rec in (data or {}).get("recordings",[]):
            credits=rec.get("artist-credit",[])
            if key(rec.get("title"))==key(title) and any(key(c.get("name"))==key(artist) or key(c.get("artist",{}).get("name"))==key(artist) for c in credits):
                matched=rec;break
        if not matched:
            row.update(valid=False,reason="no exact MusicBrainz recording match")
        else:
            aid=matched["artist-credit"][0]["artist"]["id"]
            row.update(recording_mbid=matched["id"],artist_mbid=aid)
            m,d=call("https://api.listenbrainz.org/1/lb-radio/artist/"+aid,{"mode":"easy","max_similar_artists":10,"max_recordings_per_artist":5,"pop_begin":80,"pop_end":100})
            row.update(radio_http=m.get("http"),radio_ms=m["ms"])
            rows=[t for group in (d or {}).values() if isinstance(group,list) for t in group if isinstance(t,dict) and t.get("recording_mbid")] if isinstance(d,dict) else []
            counts={t["recording_mbid"]:t.get("total_listen_count") for t in rows}
            ids=list(counts)[:50]
            tracks=[]
            if ids:
                m2,d2=call("https://api.listenbrainz.org/1/metadata/recording/",body={"recording_mbids":ids,"inc":"artist tag"})
                row.update(metadata_http=m2.get("http"),metadata_ms=m2["ms"])
                for mid,v in (d2 or {}).items() if isinstance(d2,dict) else []:
                    if not isinstance(v,dict): continue
                    tracks.append({"mbid":mid,"title":(v.get("recording") or {}).get("name"),"artist":(v.get("artist") or {}).get("name"),"tags":v.get("tag"),"listens":counts.get(mid)})
            row.update(count=len(ids),metadata_count=len(tracks),tracks=tracks,valid=bool(tracks))
        report.append(row);print("BENCH "+json.dumps(row,ensure_ascii=False),flush=True)
        if meta.get("http") in (429,503) or row.get("radio_http") in (429,503): break
        time.sleep(1.2)
    return report
if __name__=="__main__":
    with ThreadPoolExecutor(max_workers=2) as pool:
        a=pool.submit(soundalike);b=pool.submit(listenbrainz)
        rows=a.result()+b.result()
    with open("radio-benchmark.json","w",encoding="utf-8") as f: json.dump(rows,f,ensure_ascii=False,indent=2)
    for provider in sorted({r["provider"] for r in rows}):
        subset=[r for r in rows if r["provider"]==provider]
        print("SUMMARY",provider,"valid",sum(bool(r.get("valid")) for r in subset),"/",len(subset),"median initial ms",statistics.median(r["ms"] for r in subset))
