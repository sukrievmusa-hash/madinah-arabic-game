"""Глубокая проверка: каждое задание проходится до конца случайными нажатиями (верными и неверными),
на каждом шаге — поиск ошибок JS и вылезающего текста."""
import asyncio, os, json, random, sys
from playwright.async_api import async_playwright
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from sweep import serve, DETECT, MODES
URL = 'http://game.local/madinah_arabic_game.html'
OUT = '/tmp/deep'; os.makedirs(OUT, exist_ok=True)
RUN = '_'.join(sys.argv[1:3]).replace(',', '.')
LESSONS = [int(x) for x in (sys.argv[2] if len(sys.argv)>2 else '1,9').split(',')]
CLICK = r"""(()=>{
  const ok=e=>{const r=e.getBoundingClientRect();return r.width>0&&r.height>0&&!e.disabled&&!e.classList.contains('lock')&&!e.classList.contains('used')&&getComputedStyle(e).pointerEvents!=='none'};
  const nq=document.querySelector('#nq');if(nq&&ok(nq)&&Math.random()<.6){nq.click();return 'next'}
  const skip='#bk,.back,#pv,.navb,#snd,.speak,#mic,#hm,#ag,#rec';
  const h=[...document.querySelectorAll('#app button')].find(e=>/Подсказка/.test(e.textContent)&&ok(e));if(h&&Math.random()<.5){h.click();return 'hint'}
  const c=[...document.querySelectorAll('#app button, #app .opt, #app .mc, #app .letter, #iqra button')].filter(e=>ok(e)&&!e.matches(skip));
  if(!c.length){const ag=document.querySelector('#hm');if(ag)return 'end';return 'none'}
  const e=c[Math.random()*c.length|0];e.click();return (e.id||e.className||e.tagName).toString().slice(0,20)})()"""

async def main(cfgs):
    issues = {}; random.seed(1)
    async with async_playwright() as p:
        b = await p.chromium.launch(args=['--no-sandbox'])
        for vw, f, sc in cfgs:
            ctx = await b.new_context(viewport={'width': vw[0], 'height': vw[1]})
            await ctx.route('https://**', lambda r: r.abort()); await ctx.route('http://game.local/**', serve)
            pg = await ctx.new_page(); errs = []
            pg.on('pageerror', lambda e: errs.append(str(e)[:160]))
            pg.on('dialog', lambda d: asyncio.ensure_future(d.dismiss()))
            await pg.goto(URL)
            await pg.evaluate(f"localStorage.setItem('madinah_ui',JSON.stringify({{arf:'{f}',fa:{sc},fr:{min(sc,140)}}}));localStorage.setItem('madinah_v1',JSON.stringify({{box:{{}},les:1,iqra:false}}))")
            await pg.reload(); await pg.wait_for_timeout(800)
            tag = f'{vw[0]}-{f}-{sc}'
            for les in LESSONS:
                for m in MODES + ['mix', 'due', 'dmix']:
                    if m in ('say', 'vocab', 'blitz'): continue
                    if m in MODES:
                        okm = await pg.evaluate(f"(()=>{{S.les={les};const x=modeById('{m}');return !!x&&!modeOff(x)}})()")
                        if not okm: continue
                        await pg.evaluate(f"R=null;start('{m}')")
                    elif m == 'mix':
                        if not await pg.evaluate(f"(S.les={les},allLive().length>0)"): continue
                        await pg.evaluate("R=null;start('mix')")
                    elif m == 'dmix':
                        if les > 23: continue
                        await pg.evaluate(f"DMODE={{v:1,les:{les}}};start('dmix')")
                    else:
                        if les != 1: continue
                        await pg.evaluate("for(const k in S.box){S.last[k]=DAY()-40};DMODE={due:true,v:0,les:0};dueWords().length&&start('dmix')")
                    e0 = len(errs)
                    for step in range(60):
                        r = await pg.evaluate(CLICK)
                        await pg.wait_for_timeout(70 if r != 'next' else 160)
                        found = await pg.evaluate(DETECT)
                        if found:
                            key = f'{tag}-L{les}-{m}'
                            if key not in issues:
                                issues[key] = found[:5]; await pg.screenshot(path=f'{OUT}/{key}.png')
                        if r in ('end', 'none'): break
                    if len(errs) > e0:
                        issues[f'{tag}-L{les}-{m}-JS'] = errs[e0:e0 + 3]
                        await pg.screenshot(path=f'{OUT}/{tag}-L{les}-{m}-JS.png')
                    await pg.evaluate("try{iqraStop()}catch(e){};DMODE=null;R=null;home()")
            await ctx.close()
        await b.close()
    json.dump(issues, open(f'{OUT}/issues-{RUN}.json', 'w'), ensure_ascii=False, indent=1)
    print('problems:', len(issues))
    for k, v in issues.items(): print(k, json.dumps(v, ensure_ascii=False)[:300])

if __name__ == '__main__':
    C={'m':((390, 844), 'madina', 170),'a':((800, 1280), 'amiri', 100),'t':((390, 844), 'turk', 100)}
    asyncio.run(main([C[sys.argv[1]]]))
