(function () {
  'use strict';
  // Only injected on a fixed Yangshipin TV route. Use the site's own selector
  // and media controls. A highlighted channel alone is not a new frame.
  if (window.__starflowYsp) return;
  var current;
  var style = document.createElement('style');
  style.textContent = [
    'html.sf-ysp,html.sf-ysp body{margin:0!important;overflow:hidden!important;background:black!important}',
    '.sf-ysp .c-container{position:fixed!important;top:0!important;left:0!important;width:100vw!important;height:100vh!important;z-index:2147483646!important;background:black!important;margin:0!important;padding:0!important}',
    '.sf-ysp .c-container .video-con,.sf-ysp .c-container video{width:100%!important;height:100%!important;object-fit:contain!important}',
    '.sf-ysp .c-container[data-sf-warning]::after{content:attr(data-sf-warning);position:absolute;inset:0;display:flex;align-items:center;justify-content:center;background:#111;color:white;font-size:3vw;z-index:2147483647}'
  ].join('');
  document.head.appendChild(style);

  function text(node) {
    return node ? String(node.textContent || '').replace(/\s+/g, '').replace(/（/g, '(').replace(/）/g, ')') : '';
  }
  function selected(s) {
    return location.href === s.url && text(document.querySelector('.tvSelect')) === s.label;
  }
  function media() {
    return document.querySelector('.c-container .video-con video');
  }
  function clear(s) {
    if (!s || !s.old) return;
    ['emptied', 'loadstart'].forEach(function (e) { s.old.removeEventListener(e, s.reset); });
  }
  function start(url, label, reuse) {
    var old = media();
    var next;
    if (reuse) {
      if (!current || !current.playing || !selected(current) || !old) return false;
      var buttons = document.querySelectorAll('.tv-main-con-r-list-left-imga');
      for (var i = 0; i < buttons.length; i++) {
        if (text(buttons[i]) === label) { next = buttons[i]; break; }
      }
      if (!next || label === current.label) return false;
    }
    clear(current);
    var s = current = { url: url, label: label, old: old, changed: !reuse,
      playing: false, video: null, frame: false, quality: '', lowSince: null };
    document.documentElement.classList.add('sf-ysp');
    var box = document.querySelector('.c-container');
    if (box) box.removeAttribute('data-sf-warning');
    if (reuse) {
      s.reset = function () { s.changed = true; };
      ['emptied', 'loadstart'].forEach(function (e) { old.addEventListener(e, s.reset); });
      next.click();
    } else {
      s.old = null;
    }
    return true;
  }
  function tune(s, video, highest) {
    // "蓝光 1080P" is FHD. Do not click channel labels or unrelated page text.
    var target = highest ? 2160 : 1080;
    if (s.preference !== target) { s.preference = target; s.quality = ''; }
    if (s.quality === target || (video.videoHeight >= target && (highest || video.videoHeight === target))) return;
    var items = document.querySelectorAll('.c-container .bei-list .item');
    var best = null, rank = 0, uhd = null;
    for (var i = 0; i < items.length; i++) {
      var label = text(items[i]).toUpperCase();
      var h = /2160P|4K/.test(label) ? 2160 : /1080P/.test(label) ? 1080 : 0;
      if (h === 2160) uhd = items[i];
      if (h && h <= target && h > rank) { best = items[i]; rank = h; }
    }
    if (!best && uhd && video.videoHeight < 1080) { best = uhd; rank = 2160; }
    if (!best || rank === video.videoHeight || (rank < video.videoHeight && highest)) return;
    s.quality = target;
    best.click();
  }
  function status(url, highest) {
    var s = current;
    if (!s || s.url !== url || !selected(s)) return '';
    var box = document.querySelector('.c-container');
    if (!box) return '';
    var notice = box.querySelector('.loading1-main .txt-b');
    if (notice && notice.offsetHeight > 0 && /版权|暂停提供|地区限制|请登录|会员专享/.test(text(notice))) return 'restricted';
    var v = media();
    if (!v || (!s.changed && v === s.old)) return '';
    clear(s);
    s.old = null;
    s.changed = true;
    if (s.video !== v) {
      s.video = v;
      s.frame = false;
      s.lastTime = v.currentTime;
      s.quality = '';
      if (typeof v.requestVideoFrameCallback === 'function') {
        try {
          v.requestVideoFrameCallback(function () {
            if (s === current && s.video === v && selected(s)) s.frame = true;
          });
        } catch (ignore) {}
      }
    }
    if (s.blocked) { if (!v.paused) v.pause(); return 'low'; }
    if (!v.videoWidth || !v.videoHeight || v.readyState < 2 || v.paused) return '';
    if (!s.frame && !(v.currentTime > s.lastTime)) return '';
    s.frame = true;
    s.playing = true;
    if (v.videoHeight < 1080) {
      if (s.lowSince === null) s.lowSince = Date.now();
      if (Date.now() - s.lowSince >= 8000) {
        s.blocked = true;
        v.pause();
        box.setAttribute('data-sf-warning', '当前频道未达到 1080P，请切换频道');
        return 'low';
      }
    } else s.lowSince = null;
    var size = v.videoWidth + '×' + v.videoHeight;
    tune(s, v, highest);
    return size;
  }
  function exit() {
    clear(current);
    current = null;
    document.documentElement.classList.remove('sf-ysp');
  }
  window.__starflowYsp = { start: start, status: status, exit: exit };
}());
