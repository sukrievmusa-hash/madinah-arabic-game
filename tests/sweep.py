"""Прогон всех заданий: шрифты × размер текста × экран. Ищет текст, вылезающий из рамок,
горизонтальную прокрутку и ошибки JS. Скриншоты проблемных экранов — в /tmp/sweep/."""
import asyncio, os, sys, json
from playwright.async_api import async_playwright
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
URL = 'http://game.local/madinah_arabic_game.html'
OUT = '/tmp/sweep'; os.makedirs(OUT, exist_ok=True)

async def serve(r):
    pth = ROOT + r.request.url.split('game.local', 1)[1].split('?')[0]
    if os.path.isfile(pth): await r.fulfill(path=pth)
    else: await r.fulfill(status=404, body='')

DETECT = r"""(()=>{
 const out=[];const card=document.querySelector('#app').getBoundingClientRect();
 const vis=e=>{const r=e.getBoundingClientRect();return r.width>0&&r.height>0&&getComputedStyle(e).visibility!=='hidden'};
 for(const e of document.querySelectorAll('#app *, header *, #uiset *')){
   if(!vis(e)||e.closest('details:not([open]) > :not(summary)')||e.closest('.uiset'))continue;const cs=getComputedStyle(e);
   if(e.closest('svg')||['IMG','svg','path','circle','IFRAME','INPUT','TEXTAREA','SELECT','OPTION'].includes(e.tagName))continue;
   const hasText=[...e.childNodes].some(n=>n.nodeType===3&&n.nodeValue.trim());
   if(!hasText)continue;
   // текст выходит за рамку самого элемента (у кнопок, плиток с фиксированным размером)
   const oy=e.scrollHeight-e.clientHeight,ox=e.scrollWidth-e.clientWidth;
   const fixed=(cs.overflow!=='visible'||cs.height.endsWith('px'))&&e.clientHeight>0;
   const rng=document.createRange();rng.selectNodeContents(e);const tr=rng.getBoundingClientRect(),er=e.getBoundingClientRect();
   const bt=parseFloat(cs.borderTopWidth)||0;
   const spill=(tr.bottom-er.bottom>3)||(er.top-tr.top>3)||(tr.right-er.right>3)||(er.left-tr.left>3);
   const isBox=['BUTTON','A','LABEL'].includes(e.tagName)||/\b(letter|opt|mc|chip|ab|af|vc|prow|pl|vrow)\b/.test(e.className);
   if(isBox&&(spill||(fixed&&(oy>3||ox>3))))out.push({c:(e.tagName+'.'+String(e.className)).slice(0,40),t:e.textContent.trim().slice(0,20),oy,ox,dy:Math.round(tr.bottom-er.bottom),dx:Math.round(tr.right-er.right)});
   // вылезает за карточку
   if(er.right>card.right+4||er.left<card.left-4)out.push({c:'OUT-CARD '+(e.tagName+'.'+String(e.className)).slice(0,34),t:e.textContent.trim().slice(0,20)});
 }
 if(document.documentElement.scrollWidth>innerWidth+1)out.push({c:'H-SCROLL',t:String(document.documentElement.scrollWidth)});
 return out})()"""

MODES = ['pic','listen','match','build','trans','rtrans','phrase','cards','say','g_demo','g_sun','g_prep','g_lam','g_naat','g_poss','g_pl','g_forms','vocab','blitz']
SCREENS = ['home','progress','repeat','alphabet','alpha1','dict','backup','support','settings','videos','video']

async def run(fonts, scales, views, only=None):
    issues = {}
    async with async_playwright() as p:
        b = await p.chromium.launch(args=['--no-sandbox'])
        for vw in views:
            for f in fonts:
                for sc in scales:
                    ctx = await b.new_context(viewport={'width': vw[0], 'height': vw[1]})
                    await ctx.route('https://**', lambda r: r.abort())
                    await ctx.route('http://game.local/**', serve)
                    pg = await ctx.new_page(); errs = []
                    pg.on('pageerror', lambda e: errs.append(str(e)[:120]))
                    await pg.goto(URL)
                    await pg.evaluate(f"localStorage.setItem('madinah_ui',JSON.stringify({{arf:'{f}',fa:{sc[0]},fr:{sc[1]}}}));localStorage.setItem('madinah_v1',JSON.stringify({{box:{{}},les:1,iqra:false}}))")
                    await pg.reload(); await pg.wait_for_timeout(900)
                    await pg.evaluate("document.fonts.ready")
                    tag = f'{vw[0]}-{f}-{sc[0]}'
                    jobs = []
                    for m in MODES:
                        # урок, где режим есть
                        jobs.append(('mode', m))
                    for s in SCREENS: jobs.append(('scr', s))
                    for kind, m in jobs:
                        if only and m not in only: continue
                        if kind == 'mode':
                            les = await pg.evaluate(f"""(()=>{{for(const n of [1,3,4,5,6,8,9,10,12,16,24,30,60,75]){{S.les=n;const x=modeById('{m}');if(x&&!modeOff(x))return n}}return 0}})()""")
                            if not les: continue
                            await pg.evaluate(f"S.les={les};R=null;start('{m}')")
                            await pg.wait_for_timeout(350)
                            # пройти знакомство с новыми словами
                            for _ in range(8):
                                if await pg.locator('#app #nx:has-text("Запомнил")').count():
                                    await pg.click('#app #nx'); await pg.wait_for_timeout(200)
                                else: break
                        else:
                            js = {'home':"home()",'progress':"S.les=1;progress()",'repeat':"repeatList()",'alphabet':"alphabet()",'alpha1':"alphabet(27)",
                                  'dict':"dict(1)",'backup':"backupScreen()",'support':"support()",'settings':"home();openSettings()",'videos':"videos(1)",'video':"video(3)"}[m]
                            await pg.evaluate("closeSettings()") if m != 'settings' else None
                            await pg.evaluate(js); await pg.wait_for_timeout(450)
                        await pg.wait_for_timeout(250)
                        found = await pg.evaluate(DETECT)
                        if found:
                            key = f'{tag}-{m}'
                            issues[key] = found[:8]
                            await pg.screenshot(path=f'{OUT}/{key}.png')
                        if m == 'settings': await pg.evaluate("closeSettings()")
                    if errs: issues[f'{tag}-JS'] = errs[:5]
                    await ctx.close()
        await b.close()
    return issues

if __name__ == '__main__':
    fonts = ['madina', 'amiri', 'turk']
    scales = [(100, 100), (170, 140)]
    views = [(390, 844), (800, 1280)]
    only = sys.argv[1].split(',') if len(sys.argv) > 1 else None
    res = asyncio.run(run(fonts, scales, views, only))
    json.dump(res, open(f'{OUT}/issues.json', 'w'), ensure_ascii=False, indent=1)
    from collections import Counter
    cnt = Counter()
    for k, v in res.items():
        for it in v: cnt[(k.split('-', 3)[-1], it.get('c', '')[:30] if isinstance(it, dict) else 'JS')] += 1
    print('screens with issues:', len(res))
    for (m, c), n in sorted(cnt.items()): print(f'{m:10} {c:32} ×{n}')
