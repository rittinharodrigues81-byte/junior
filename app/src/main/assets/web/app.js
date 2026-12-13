(() => {
'use strict';
// Gatinho em janela flutuante: o Android (CatService) manda as teclas/mouse por window.bongo.*
const W = 612, H = 354;                      // tamanho da arte original
const $ = (id) => document.getElementById(id);
const stage = $('stage'), bg = $('bg'), cover = $('cover'), canvas = $('live2d');
const clamp = (v, a, b) => Math.min(b, Math.max(a, v));
const log = (...a) => console.log('[gatinho]', ...a);
const status = (ok, txt) => { try { if (window.GatoNativo) GatoNativo.status(ok, String(txt)); } catch (e) {} };

const q = new URLSearchParams(location.search);
const modelId = ['standard', 'keyboard'].includes(q.get('model')) ? q.get('model') : 'standard';
const base = `models/${modelId}/`;
const lite = q.get('lite') === '1';           // modo leve (opcional, desligado por padrão): menos quadros, resolução 1x, sem antialias
bg.src = base + 'resources/background.png';

// ---------- estado de entrada ----------
const pressed = [];                          // [{name, side}] na ordem em que foram apertadas
let mouseL = false, mouseR = false;
const ptr = { tx: 0, ty: 0, x: 0, y: 0, init: false };   // alvo e posição suavizada (-1..1)
let byName = new Map();

function keyUrl(k) { return `${base}resources/${k.side}-keys/${k.name}.png`; }
// Uma <img> por tecla, criada uma única vez com posição e tamanho fixos. Mostrar/esconder só muda a visibilidade:
// assim nunca aparece a imagem de uma tecla esticada no lugar de outra (isso parecia uma pata duplicada).
const keyEls = new Map();
function keyEl(k) {
  let el = keyEls.get(k.name);
  if (!el) {
    el = document.createElement('img');
    el.alt = ''; el.draggable = false; el.decoding = 'sync';
    const st = el.style;
    st.left = k.x / W * 100 + '%'; st.top = k.y / H * 100 + '%'; st.width = k.w / W * 100 + '%'; st.height = k.h / H * 100 + '%';
    st.visibility = 'hidden';
    el.src = keyUrl(k);
    stage.appendChild(el);
    keyEls.set(k.name, el);
    if (el.decode) el.decode().catch(() => {});      // deixa a imagem pronta antes do primeiro uso
  }
  return el;
}
const shown = { left: null, right: null };           // imagem de tecla visível em cada pata
let leftCount = 0, rightCount = 0, activeUntil = 0;
const touch = () => { activeUntil = performance.now() + 2500; };
function refreshOverlays() {
  leftCount = 0; rightCount = 0;
  for (const p of pressed) { if (p.side === 'left') leftCount++; else rightCount++; }
  for (const side of ['left', 'right']) {
    let last = null;
    for (const p of pressed) if (p.side === side) last = p;
    const k = last && byName.get(last.name);
    const want = k ? keyEl(k) : null;
    if (shown[side] !== want) {
      if (shown[side]) shown[side].style.visibility = 'hidden';
      if (want) want.style.visibility = 'visible';
      shown[side] = want;
    }
  }
}
function setPointer(nx, ny) {                // mesma conta do app desktop
  ptr.tx = clamp(1 - 2 * nx, -1, 1); ptr.ty = clamp(1 - 2 * ny, -1, 1);
  if (!ptr.init) { ptr.x = ptr.tx; ptr.y = ptr.ty; ptr.init = true; }
}
// API chamada pelo Android
window.bongo = {
  key(name, down) {
    const k = byName.get(name); if (!k) return;            // tecla sem imagem = inerte (igual ao desktop)
    const i = pressed.findIndex(p => p.name === name);
    if (down && i < 0) pressed.push({ name, side: k.side });
    if (!down && i >= 0) pressed.splice(i, 1);
    touch(); refreshOverlays();
  },
  mouse(nx, ny, left, right) { setPointer(nx, ny); mouseL = !!left; mouseR = !!right; touch(); },
  reset() { pressed.length = 0; mouseL = mouseR = false; refreshOverlays(); },
};

// ---------- Live2D (bibliotecas baixadas no build para assets/web/lib) ----------
function loadScript(src) { return new Promise((ok, no) => { const s = document.createElement('script'); s.src = src; s.onload = ok; s.onerror = () => no(new Error('não achei ' + src)); document.head.appendChild(s); }); }
async function loadLibs() {
  for (const f of ['pixi.min.js', 'live2dcubismcore.min.js', 'pixi-live2d-display-cubism4.min.js']) await loadScript('lib/' + f);
  if (!window.PIXI || !PIXI.live2d || !window.Live2DCubismCore) throw new Error('bibliotecas Live2D incompletas');
}
let pixiApp = null;
function layout() {
  const s = Math.min(innerWidth / W, innerHeight / H);
  stage.style.width = W * s + 'px'; stage.style.height = H * s + 'px';
  if (pixiApp) { pixiApp.renderer.resize(W * s, H * s); pixiApp.stage.scale.set(s); }
}
addEventListener('resize', layout);

let RAW = null, IDX = null;
function bindParams(core) {                  // parâmetros crus do Live2D Core (arrays tipados)
  const m = core.getModel ? core.getModel() : core._model;
  RAW = m.parameters; IDX = new Map();
  Array.from(RAW.ids).forEach((id, i) => IDX.set(id, i));
}
function setNorm(id, v) {                    // -1..1 -> faixa do parâmetro (igual ao desktop)
  const i = IDX.get(id); if (i === undefined) return false;
  const min = RAW.minimumValues[i], max = RAW.maximumValues[i], def = RAW.defaultValues[i];
  v = clamp(v, -1, 1);
  RAW.values[i] = v >= 0 ? def + (max - def) * v : def + (def - min) * v;
  return true;
}
function addParam(id, v, w) {
  const i = IDX.get(id); if (i === undefined) return;
  RAW.values[i] = clamp(RAW.values[i] + v * w, RAW.minimumValues[i], RAW.maximumValues[i]);
}
function setRaw(id, v) { const i = IDX.get(id); if (i !== undefined) RAW.values[i] = v; }
const INPUT_IDS = ['ParamMouseX', 'ParamMouseY', 'ParamAngleX', 'ParamAngleY', 'ParamAngleZ', 'ParamEyeBallX', 'ParamEyeBallY',
  'CatParamLeftHandDown', 'CatParamRightHandDown', 'ParamMouseLeftDown', 'ParamMouseRightDown'];
const INPUT_VALUES = new Array(INPUT_IDS.length).fill(0);
const BREATH = [['ParamAngleX', 0, 15, 6.5345], ['ParamAngleY', 0, 8, 3.5345], ['ParamAngleZ', 0, 10, 5.5345], ['ParamBodyAngleX', 0, 4, 15.5345], ['ParamBreath', 0.5, 0.5, 3.2345]];

let fpsAtual = 0, fell = false, stageName = 'iniciando';
function recover() {                         // volta ao Live2D se ele começar a animar depois de um fallback
  if (!fell) return; fell = false;
  cover.style.display = 'none'; bg.style.display = ''; canvas.style.display = '';
}
function fallback(why) {                     // garante que o gato apareça mesmo sem Live2D
  if (fell) return; fell = true;
  log('fallback:', why);
  cover.src = base + 'resources/cover.png';
  cover.style.display = 'block'; bg.style.display = 'none'; canvas.style.display = 'none';
  status(false, 'Gato estático (Live2D falhou): ' + why);
}

async function startLive2D() {
  stageName = 'carregando bibliotecas (lib/*.js)';
  await loadLibs();
  stageName = 'criando WebGL';
  PIXI.live2d.Live2DModel.registerTicker(PIXI.Ticker);
  pixiApp = new PIXI.Application({ view: canvas, width: W, height: H, transparent: true, backgroundAlpha: 0, antialias: !lite, resolution: lite ? 1 : (window.devicePixelRatio || 1), autoDensity: true });
  pixiApp.renderer.backgroundAlpha = 0;
  pixiApp.stage.interactiveChildren = false;   // sem toque no gato: não gasta tempo procurando o que foi tocado
  stageName = 'carregando o modelo';
  const model = await PIXI.live2d.Live2DModel.from(base + 'cat.model3.json', { autoInteract: false });
  pixiApp.stage.addChild(model);             // canvas do modelo = 612x354, origem no canto superior esquerdo
  layout();
  const im = model.internalModel, core = im.coreModel;
  im.eyeBlink = { updateParameters() {} };   // piscar e respiração próprios, iguais ao app original
  im.breath = { updateParameters() {} };
  bindParams(core);
  stageName = 'modelo carregado, esperando 1º quadro';
  let last = performance.now(), reported = false, broke = false;
  function applyInput() {                    // roda uma vez por quadro, logo antes do Core atualizar o modelo
    if (broke) return;
    const now = performance.now();
    if (lite) {                              // só no modo leve: 30 quadros/s em uso, 12 parado
      const alvo = now < activeUntil ? 30 : 12;
      if (alvo !== fpsAtual) { fpsAtual = alvo; PIXI.Ticker.shared.maxFPS = alvo; if (pixiApp) pixiApp.ticker.maxFPS = alvo; }
    }
    try {
      const dt = (now - last) / 1000; last = now;
      const a = 1 - Math.pow(0.75, dt * 60);
      ptr.x += (ptr.tx - ptr.x) * a; ptr.y += (ptr.ty - ptr.y) * a;
      if (Math.hypot(ptr.tx - ptr.x, ptr.ty - ptr.y) < 0.002) { ptr.x = ptr.tx; ptr.y = ptr.ty; }
      const z = clamp(-ptr.x * ptr.y, -1, 1);
      INPUT_VALUES[0] = ptr.x; INPUT_VALUES[1] = ptr.y; INPUT_VALUES[2] = ptr.x; INPUT_VALUES[3] = ptr.y; INPUT_VALUES[4] = z;
      INPUT_VALUES[5] = ptr.x; INPUT_VALUES[6] = ptr.y; INPUT_VALUES[7] = leftCount > 0 ? 1 : 0; INPUT_VALUES[8] = rightCount > 0 ? 1 : 0;
      INPUT_VALUES[9] = mouseL ? 1 : 0; INPUT_VALUES[10] = mouseR ? 1 : 0;
      for (let k = 0; k < INPUT_IDS.length; k++) setNorm(INPUT_IDS[k], INPUT_VALUES[k]);
      const t = now / 1000;
      for (let k = 0; k < BREATH.length; k++) { const b = BREATH[k]; addParam(b[0], b[1] + b[2] * Math.sin(2 * Math.PI * t / b[3]), 0.5); }
      if (t % 5 < 0.18) { setRaw('ParamEyeLOpen', 0); setRaw('ParamEyeROpen', 0); }
      if (!reported) {
        reported = true;
        if (fell) recover();                 // os quadros chegaram depois do prazo (ex.: tela apagada ao iniciar)
        status(true, `Live2D ok · pata do teclado: ${IDX.has('CatParamLeftHandDown') ? 'sim' : 'NÃO'} · pata do mouse: ${IDX.has('ParamMouseX') ? 'sim' : 'NÃO'}`);
      }
    } catch (e) { broke = true; log('erro no quadro', e); fallback('erro ao animar: ' + e.message); }
  }
  im.on('beforeModelUpdate', applyInput);    // único gancho: evento emitido pela biblioteca logo antes de model.update()
  const conferir = () => {                   // só acusa falha se a janela estiver visível (com a tela apagada o navegador pausa os quadros)
    if (reported) return;
    if (document.visibilityState === 'visible') fallback('modelo carregou mas não animou em 3s (etapa: ' + stageName + ')');
    else setTimeout(conferir, 3000);
  };
  setTimeout(conferir, 3000);
}

// ---------- inicialização ----------
layout();
fetch(base + 'keymap.json').then(r => r.json()).then(km => {
  byName = new Map(km.keys.map(k => [k.name, k]));
  setTimeout(() => km.keys.forEach(keyEl), 300);
}).catch(e => log('keymap', e));
const timeout = new Promise((_, no) => setTimeout(() => no(new Error('tempo esgotado (etapa: ' + stageName + ')')), 10000));
Promise.race([startLive2D(), timeout]).catch(e => { console.error(e); fallback((e.message || e) + ' (etapa: ' + stageName + ')'); });
})();
