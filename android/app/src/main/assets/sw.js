const CACHE="cth-monitor-v2.8.0";
const SHELL=["./","./index.html","./manifest.json","./icon.svg"];
self.addEventListener("install",e=>{e.waitUntil(caches.open(CACHE).then(c=>c.addAll(SHELL)).then(()=>self.skipWaiting()))});
self.addEventListener("activate",e=>{e.waitUntil(caches.keys().then(ks=>Promise.all(ks.filter(k=>k!==CACHE).map(k=>caches.delete(k)))).then(()=>self.clients.claim()))});
self.addEventListener("fetch",e=>{
  if(e.request.method!=="GET")return;
  const url=new URL(e.request.url);
  const liveApi=["api.wheretheiss.at","tle.ivanstanojevic.me","www.data.jma.go.jp","images-api.nasa.gov","api.github.com"].includes(url.hostname);
  const model=url.hostname==="cdn.jsdelivr.net";
  /* Live data + page navigation: network first so satellite/update data is
     never stale; fall back to cache only when offline. */
  if(liveApi||e.request.mode==="navigate"){
    e.respondWith(fetch(e.request).then(res=>{
      if(res&&res.ok){const copy=res.clone();caches.open(CACHE).then(c=>c.put(e.request,copy))}
      return res;
    }).catch(()=>caches.match(e.request).then(hit=>hit||caches.match("./index.html"))));
    return;
  }
  /* Models + shell assets: cache first (offline hand/face models). */
  e.respondWith(caches.match(e.request).then(hit=>{
    const net=fetch(e.request).then(res=>{
      if(res&&(res.ok||res.type==="opaque")&&(model||url.origin===location.origin)){
        const copy=res.clone();caches.open(CACHE).then(c=>c.put(e.request,copy));
      }return res;
    }).catch(()=>hit);
    return hit||net;
  }));
});
