const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');
const vm = require('node:vm');

const scriptPath = path.resolve(
  __dirname,
  '../../main/assets/official_live_fullscreen.js'
);

function createHarness(options = {}) {
  const classNames = new Set();
  const styles = new Map();
  const listeners = new Map();
  let fullscreenRequests = 0;
  let observerCount = 0;
  let intervalCount = 0;
  const qualityClicks = [];
  let pendingVideoFrameCallback = null;
  const intervalCallbacks = new Map();
  let clockMs = 0;
  let totalFrames = 0;
  let droppedFrames = 0;

  const video = {
    paused: options.videoPaused === true,
    videoWidth: options.videoWidth || 1920,
    videoHeight: options.videoHeight || 1080,
    currentTime: 0,
    readyState: options.readyState === undefined ? 4 : options.readyState,
    buffered: {
      length: 1,
      start() { return 0; },
      end() { return video.currentTime + 2; },
    },
    getVideoPlaybackQuality() {
      return { totalVideoFrames: totalFrames, droppedVideoFrames: droppedFrames };
    },
    pause() { this.paused = true; },
    removeAttribute() {},
    addEventListener(name, callback) {
      listeners.set(name, callback);
    },
    requestVideoFrameCallback(callback) {
      if (options.supportsVideoFrameCallback !== false) {
        pendingVideoFrameCallback = callback;
        return 1;
      }
      return undefined;
    },
    requestFullscreen() {
      fullscreenRequests += 1;
      return options.rejectFullscreen
        ? Promise.reject(new Error('fullscreen denied'))
        : Promise.resolve();
    },
  };
  const player = {
    attributes: new Map(),
    setAttribute(name, value) {
      this.attributes.set(name, value);
    },
    removeAttribute(name) {
      this.attributes.delete(name);
    },
    querySelector(selector) {
      return selector === 'video' ? video : null;
    },
  };
  const qualityElements = (options.qualities || []).map((label) => ({
    textContent: label,
    innerText: label,
    hidden: false,
    offsetParent: {},
    click() {
      qualityClicks.push(label);
      const heights = { '流畅': 360, '标清': 480, '高清': 720, '超清': 1080, '1080P': 1080, '4K': 2160, '2160P': 2160 };
      if (heights[label]) video.videoHeight = heights[label];
    },
    getAttribute() {
      return '';
    },
    matches() {
      return false;
    },
  }));
  const documentElement = {
    classList: {
      add(name) {
        classNames.add(name);
      },
      remove(name) {
        classNames.delete(name);
      },
      contains(name) {
        return classNames.has(name);
      },
    },
  };
  const document = {
    documentElement,
    body: {},
    fullscreenElement: null,
    webkitFullscreenElement: null,
    head: {
      appendChild(node) {
        styles.set(node.id, node);
      },
    },
    createElement(tagName) {
      assert.equal(tagName, 'style');
      return { id: '', textContent: '' };
    },
    getElementById(id) {
      if (id === 'player' && options.fallbackPlayer !== true) return player;
      return styles.get(id) || null;
    },
    querySelector(selector) {
      if (options.fallbackPlayer === true && selector === '.video_box') return player;
      return null;
    },
    querySelectorAll() {
      return qualityElements;
    },
  };
  class MutationObserver {
    constructor(callback) {
      this.callback = callback;
      observerCount += 1;
      harnessObserver = this;
    }
    observe() {}
    disconnect() {}
  }
  let harnessObserver = null;
  const context = {
    document,
    MutationObserver,
    Promise,
    JSON,
    Date: { now: () => clockMs },
    setInterval(callback) {
      intervalCount += 1;
      intervalCallbacks.set(intervalCount, callback);
      return intervalCount;
    },
    clearInterval(id) {
      intervalCallbacks.delete(id);
    },
    setTimeout(callback) {
      callback();
      return 1;
    },
    clearTimeout() {},
  };
  context.window = context;

  return {
    context,
    documentElement,
    player,
    video,
    qualityClicks,
    get fullscreenRequests() {
      return fullscreenRequests;
    },
    get observerCount() {
      return observerCount;
    },
    get intervalCount() {
      return intervalCount;
    },
    getStyle(id) {
      return styles.get(id);
    },
    trigger(name) {
      const callback = listeners.get(name);
      if (callback) callback();
    },
    triggerMutation() {
      if (harnessObserver) harnessObserver.callback();
    },
    triggerFirstFrame() {
      const callback = pendingVideoFrameCallback;
      pendingVideoFrameCallback = null;
      if (callback) callback(0, {});
    },
    advanceStableSeconds(seconds) {
      for (let i = 0; i < seconds; i += 1) {
        clockMs += 1000;
        video.currentTime += 1;
        totalFrames += 30;
        Array.from(intervalCallbacks.values()).forEach((callback) => callback());
      }
    },
    advanceWithoutPlayback(seconds) {
      for (let i = 0; i < seconds; i += 1) {
        clockMs += 1000;
        Array.from(intervalCallbacks.values()).forEach((callback) => callback());
      }
    },
  };
}

test('official player is promoted to a viewport-sized fullscreen layer', async () => {
  assert.equal(fs.existsSync(scriptPath), true, 'fullscreen script must be packaged as an app asset');
  const source = fs.readFileSync(scriptPath, 'utf8');
  const harness = createHarness();

  vm.runInNewContext(source, harness.context);
  await Promise.resolve();

  assert.equal(
    harness.documentElement.classList.contains('starflow-official-fullscreen'),
    true
  );
  assert.equal(harness.player.attributes.get('data-starflow-fullscreen'), 'true');
  const style = harness.getStyle('starflow-official-fullscreen-style');
  assert.ok(style, 'fullscreen stylesheet must be installed');
  assert.match(style.textContent, /\[data-starflow-fullscreen="true"\]\s*\{[^}]*position:\s*fixed\s*!important/i);
  assert.match(style.textContent, /\[data-starflow-fullscreen="true"\]\s*\{[^}]*width:\s*100vw\s*!important/i);
  assert.match(style.textContent, /\[data-starflow-fullscreen="true"\]\s*\{[^}]*height:\s*100vh\s*!important/i);
  assert.equal(harness.fullscreenRequests, 1);
});

test('reinjection is idempotent and exit restores the webpage', () => {
  assert.equal(fs.existsSync(scriptPath), true, 'fullscreen script must be packaged as an app asset');
  const source = fs.readFileSync(scriptPath, 'utf8');
  const harness = createHarness();

  vm.runInNewContext(source, harness.context);
  vm.runInNewContext(source, harness.context);

  assert.equal(harness.observerCount, 1);
  assert.equal(harness.intervalCount, 0);
  harness.context.window.__starflowOfficialFullscreen.exit();
  assert.equal(
    harness.documentElement.classList.contains('starflow-official-fullscreen'),
    false
  );
  assert.equal(harness.player.attributes.has('data-starflow-fullscreen'), false);
});

test('fallback player selector receives the same fullscreen styling', () => {
  assert.equal(fs.existsSync(scriptPath), true, 'fullscreen script must be packaged as an app asset');
  const source = fs.readFileSync(scriptPath, 'utf8');
  const harness = createHarness({ fallbackPlayer: true });

  vm.runInNewContext(source, harness.context);

  assert.equal(harness.player.attributes.get('data-starflow-fullscreen'), 'true');
  assert.match(
    harness.getStyle('starflow-official-fullscreen-style').textContent,
    /\[data-starflow-fullscreen="true"\]\s*\{[^}]*position:\s*fixed\s*!important/i
  );
});

test('exit prevents delayed video events from re-entering native fullscreen', async () => {
  assert.equal(fs.existsSync(scriptPath), true, 'fullscreen script must be packaged as an app asset');
  const source = fs.readFileSync(scriptPath, 'utf8');
  const harness = createHarness({ videoPaused: true });

  vm.runInNewContext(source, harness.context);
  harness.context.window.__starflowOfficialFullscreen.exit();
  harness.trigger('playing');
  await Promise.resolve();

  assert.equal(harness.fullscreenRequests, 0);
});

test('a rejected native fullscreen request is not retried on every mutation', async () => {
  assert.equal(fs.existsSync(scriptPath), true, 'fullscreen script must be packaged as an app asset');
  const source = fs.readFileSync(scriptPath, 'utf8');
  const harness = createHarness({ rejectFullscreen: true });

  vm.runInNewContext(source, harness.context);
  await Promise.resolve();
  harness.triggerMutation();
  harness.triggerMutation();
  await Promise.resolve();

  assert.equal(harness.fullscreenRequests, 1);
});

function play(options, preference = 'highest') {
  const harness = createHarness(options);
  vm.runInNewContext(fs.readFileSync(scriptPath, 'utf8'), harness.context);
  harness.context.window.__starflowOfficialFullscreen.setQuality(preference);
  assert.deepEqual(harness.qualityClicks, []);
  harness.triggerFirstFrame();
  return harness;
}

test('startup skips all low choices and waits for stability before UHD', () => {
  const h = play({videoHeight:480, qualities:['流畅','高清','超清','4K']});
  assert.deepEqual(h.qualityClicks, ['超清']);
  h.advanceStableSeconds(7);
  assert.deepEqual(h.qualityClicks, ['超清']);
  h.advanceStableSeconds(1);
  assert.deepEqual(h.qualityClicks, ['超清','4K']);
  h.context.window.__starflowOfficialFullscreen.setQuality('1080p');
  h.advanceStableSeconds(8);
  assert.deepEqual(h.qualityClicks, ['超清','4K','超清']);
});

test('legacy settings cannot enable sub-FHD playback', () => {
  for (const pref of ['720p','auto','smooth']) {
    const h = play({videoHeight:720, qualities:['高清','超清']}, pref);
    assert.deepEqual(h.qualityClicks, ['超清']);
    assert.equal(h.context.window.__starflowOfficialFullscreen.getQuality(), 'highest');
  }
});

test('no menu, low-only and falsely labelled streams stop at the deadline', () => {
  for (const qualities of [[], ['流畅','高清'], ['原画']]) {
    const h = play({videoHeight:720, qualities}, '1080p');
    h.advanceStableSeconds(7);
    assert.equal(h.video.paused, false);
    h.advanceStableSeconds(1);
    assert.equal(h.video.paused, true);
    assert.equal(h.player.attributes.get('data-starflow-low'), 'true');
    h.context.window.__starflowOfficialFullscreen.exit();
    assert.equal(h.player.attributes.has('data-starflow-low'), false);
  }
});

test('an adaptive stream can recover on its own and is monitored thereafter', () => {
  const h = play({videoHeight:720});
  h.advanceStableSeconds(5);
  h.video.videoHeight = 1080;
  h.advanceStableSeconds(12);
  assert.equal(h.video.paused, false);
  h.video.videoHeight = 720;
  h.advanceStableSeconds(9);
  assert.equal(h.video.paused, true);
});

test('already high streams are never lowered to HD', () => {
  const h = play({videoHeight:2160, qualities:['自动','高清']}, '1080p');
  h.advanceStableSeconds(20);
  assert.deepEqual(h.qualityClicks, []);
});

test('1080 preference can use UHD if no FHD tier exists', () => {
  const h = play({videoHeight:720, qualities:['高清','4K']}, '1080p');
  h.advanceStableSeconds(12);
  assert.deepEqual(h.qualityClicks, ['4K']);
  assert.equal(h.video.paused, false);
});

test('older WebViews wait for loadeddata and then skip 720p', () => {
  const h = play({supportsVideoFrameCallback:false, readyState:0, videoHeight:480, qualities:['高清','超清']});
  h.trigger('loadeddata');
  assert.deepEqual(h.qualityClicks, ['超清']);
});

test('stall on UHD can fall back only to FHD, including a frozen media clock', () => {
  for (const event of ['waiting', 'stalled', 'frozen']) {
    const h = play({videoHeight:1080, qualities:['自动','高清','超清','4K']});
    h.advanceStableSeconds(8);
    if (event === 'frozen') h.advanceWithoutPlayback(3);
    else h.trigger(event);
    assert.deepEqual(h.qualityClicks, ['4K','超清']);
    h.trigger('waiting');
    assert.deepEqual(h.qualityClicks, ['4K','超清']);
  }
});

test('reports actual video resolution from the official player', () => {
  const source = fs.readFileSync(scriptPath, 'utf8');
  const harness = createHarness({ videoWidth: 1920, videoHeight: 1080 });

  vm.runInNewContext(source, harness.context);

  assert.equal(
    harness.context.window.__starflowOfficialFullscreen.getResolution(),
    '1920×1080'
  );
});

function tvPage() {
  const h = createHarness();
  const context = h.context;
  const document = context.document;
  const video = h.video;
  const apiPath = path.join(path.dirname(scriptPath), 'official_ysp.js');
  const page = 'https://www.yangshipin.cn/tv/home?pid=';
  const uh = page + '600002264', sport = page + '600099502';
  const selected = { textContent: 'CCTV4K' };
  const notice = { textContent: '', offsetHeight: 0 };
  const box = h.player;
  box.querySelector = () => notice;
  const choices = ['蓝光 1080P','超清 720P','高清 540P'].map(textContent => ({
    textContent, click() { h.qualityClicks.push(textContent); }
  }));
  const buttons = [{ textContent: 'CCTV16(4K）', click() {
    selected.textContent = this.textContent;
    context.location.href = sport;
  }}];
  document.querySelectorAll = key => key.includes('bei-list') ? choices : buttons;
  document.querySelector = key => ({
    '.tvSelect': selected, '.c-container': box, '.c-container .video-con video': video
  })[key];
  context.location = { href: uh };
  video.removeEventListener = () => {};
  vm.runInNewContext(fs.readFileSync(apiPath, 'utf8'), context);
  const api = context.__starflowYsp;
  assert.equal(api.start(uh, 'CCTV4K', false), true);
  assert.equal(api.status(uh, true), '');
  h.triggerFirstFrame();
  return {h, api, selected, notice, choices, uh, sport};
}

test('YSP changes the selected channel without counting frames from the old video', () => {
  const {api, h, uh, sport, selected} = tvPage();
  assert.equal(api.status(uh, true),'1920×1080');
  assert.equal(api.start(sport, 'CCTV16(4K)', true), true);
  assert.equal(api.status(uh, true), '');
  h.video.currentTime = 21;
  assert.equal(api.status(sport, true), '');
  h.trigger('emptied');
  h.video.currentTime = 0;
  assert.equal(api.status(sport, true), '');
  h.triggerFirstFrame();
  selected.textContent = 'CCTV16-HD';
  assert.equal(api.status(sport, true), '');
  selected.textContent = 'CCTV16(4K）';
  assert.equal(api.status(sport, true), '1920×1080');
  api.exit();
  assert.equal(api.status(sport, true), '');
});

test('YSP rejects unknown buttons, rapid reentry and mismatched URLs', () => {
  const {api, h, uh, sport} = tvPage();
  api.status(uh, true);
  assert.equal(api.start(sport,'CCTV16-HD',true), false);
  assert.equal(api.start(sport,'CCTV16(4K)',true), true);
  assert.equal(api.start(uh, 'CCTV4K',true), false);
  h.trigger('loadstart');
  h.context.location.href = uh;
  assert.equal(api.status(sport,true), '');
});

test('YSP reports measured frames, never a 4K label or a quality click', () => {
  const {api,h,choices,uh} = tvPage();
  assert.equal(api.status(uh,true),'1920×1080');
  assert.deepEqual(h.qualityClicks, []);
  choices.push({textContent:'超高清 4K', click(){ h.qualityClicks.push('4K'); }});
  assert.equal(api.status(uh,false),'1920×1080');
  assert.equal(api.status(uh,true),'1920×1080');
  assert.deepEqual(h.qualityClicks, ['4K']);
  h.video.videoHeight = 2160;
  h.video.videoWidth = 3840;
  assert.equal(api.status(uh,true),'3840×2160');
  api.status(uh,false);
  assert.deepEqual(h.qualityClicks, ['4K','蓝光 1080P']);
});

test('YSP respects a visible programme restriction and does not select a quality', () => {
  const {api,h,notice,uh} = tvPage();
  notice.textContent = '应版权方要求，暂停提供直播信号';
  notice.offsetHeight = 22;
  assert.equal(api.status(uh,true), 'restricted');
  assert.deepEqual(h.qualityClicks, []);
});

test('YSP keeps the FHD floor and does not select a mislabeled 720P tier', () => {
  const {api,h,uh} = tvPage();
  h.video.videoHeight = 720;
  api.status(uh,true);
  assert.deepEqual(h.qualityClicks,['蓝光 1080P']);
  h.advanceStableSeconds(8);
  assert.equal(api.status(uh,true),'low');
  assert.equal(h.video.paused,true);
});

test('CCTV page commit and dimensions alone are not a frame', () => {
  const h = createHarness();
  vm.runInNewContext(fs.readFileSync(scriptPath, 'utf8'), h.context);
  const api = h.context.__starflowOfficialFullscreen;
  assert.equal(api.frameSize(), '');
  h.triggerFirstFrame();
  assert.equal(api.frameSize(), '1920×1080');
});
