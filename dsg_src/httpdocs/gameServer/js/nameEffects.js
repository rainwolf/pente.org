/*
 * Animated player names: each effect plays once when the name comes into view, and again after it left and came back.
 * It also plays when the reader comes back to the window or tab.
 * People who ask their device for less motion see the plain name, unless they ticked the box in their preferences.
 * Same code in react_live_game_room/src/ui/nameEffects.js: change both.
 */
(function () {
   if (window.PenteNameEffects) {
      return;
   }
   const REDUCED = '(prefers-reduced-motion: reduce)';
   const MOTION_KEY = 'nameEffectsMotion'; // localStorage, '1' = play despite REDUCED
   // ids are org.pente.gameServer.core.NameEffect on the server
   const EFFECTS = {1: gleam, 2: comet, 3: five, 4: drop, 5: sparkle, 6: wave};
   const watched = new WeakMap(); // element -> {id, seen, stop}
   const inView = new Set(); // the watched elements on screen
   let observer = null;

   function mix(a, b, f) {
      return 'rgb(' + a.map((v, i) => Math.round(v + (b[i] - v) * f)).join(',') + ')';
   }

   function add(parent, css) {
      const n = document.createElement('span');
      n.style.cssText = 'position:absolute;' + css;
      parent.appendChild(n);
      return n;
   }

   function gradientText(p, stops, ms) {
      const s = p.text.style;
      s.backgroundImage = 'linear-gradient(' + stops + ')';
      s.backgroundSize = '300% 100%';
      s.webkitBackgroundClip = s.backgroundClip = 'text';
      s.color = 'transparent';
      p.text.animate([{backgroundPosition: '100% 0'}, {backgroundPosition: '0 0'}], {duration: ms, easing: 'ease-in-out', fill: 'both'});
      return ms;
   }

   function gleam(p) {
      const c = p.color;
      return gradientText(p, '100deg,' + c + ' 0 42%,' + mix(p.rgb, [255, 255, 255], .8) + ' 50%,' + c + ' 58% 100%', 1200);
   }

   function wave(p) {
      const c = p.color, m = (rgb) => mix(p.rgb, rgb, .65);
      return gradientText(p, '90deg,' + c + ' 0 34%,' + m([255, 47, 160]) + ' 42%,' + m([255, 176, 0]) + ' 50%,'
         + m([0, 200, 180]) + ' 58%,' + c + ' 66% 100%', 1900);
   }

   function drop(p) {
      const letters = Array.from(p.name).map((ch) => {
         const i = document.createElement('span');
         i.style.display = 'inline-block';
         i.textContent = ch;
         return i;
      });
      p.text.replaceChildren(...letters);
      letters.forEach((i, n) => i.animate([
         {transform: 'translateY(-.9em) scale(1.7)', opacity: 0, easing: 'ease-in'},
         {transform: 'none', opacity: 1, offset: .6},
         {transform: 'scale(1.14,.84)', opacity: 1, offset: .75},
         {transform: 'none', opacity: 1}], {duration: 420, delay: n * 70, fill: 'both'}));
      return 420 + letters.length * 70;
   }

   function five(p) {
      const {w, h} = p, d = Math.min(h * .62, w / 6), c = p.color;
      p.text.animate([{opacity: 0}, {opacity: 1}], {duration: 350, delay: 1000, fill: 'both'});
      for (let n = 0; n < 5; n++) {
         const s = add(p.layer, 'left:' + (w * (n + .5) / 5 - d / 2) + 'px;top:' + (h - d) / 2 + 'px;width:' + d + 'px;height:' + d
            + 'px;border-radius:50%;background:radial-gradient(circle at 35% 30%,' + mix(p.rgb, [255, 255, 255], .65) + ',' + c + ' 60%)');
         s.animate([{transform: 'scale(1.9)', opacity: 0, easing: 'ease-in'}, {transform: 'none', opacity: 1}],
            {duration: 170, delay: n * 140, fill: 'both'});
         s.animate([{transform: 'none', opacity: 1}, {transform: 'scale(1.5)', opacity: 0}],
            {duration: 380, delay: 980 + n * 30, fill: 'forwards'});
      }
      add(p.layer, 'left:0;top:' + (h / 2 - 1.5) + 'px;width:100%;height:3px;border-radius:2px;background:' + c + ';transform-origin:left')
         .animate([{transform: 'scaleX(0)', opacity: 1}, {transform: 'none', opacity: 1, offset: .6}, {transform: 'none', opacity: 0}],
            {duration: 480, delay: 740, fill: 'both'});
      return 1480;
   }

   function sparkle(p) {
      const {w, h} = p;
      // a light name sits on a dark background
      const light = (p.rgb[0] * 299 + p.rgb[1] * 587 + p.rgb[2] * 114) / 1000 > 140;
      const c = light ? '#fff' : mix(p.rgb, [255, 180, 0], .75);
      [[.06, .25], [.3, .8], [.52, .12], [.73, .72], [.95, .3]].forEach(([x, y], n) => {
         const s = h * (n % 2 ? .55 : .8);
         add(p.layer, 'left:' + (w * x - s / 2) + 'px;top:' + (h * y - s / 2) + 'px;width:' + s + 'px;height:' + s + 'px;background:' + c
            + ';clip-path:polygon(50% 0,57% 43%,100% 50%,57% 57%,50% 100%,43% 57%,0 50%,43% 43%)')
            .animate([{transform: 'scale(0) rotate(-30deg)'}, {transform: 'scale(1) rotate(10deg)'}, {transform: 'scale(0) rotate(45deg)'}],
               {duration: 650, delay: n * 190, easing: 'ease-in-out', fill: 'both'});
      });
      return 1410;
   }

   function comet(p) {
      const {w, h, color} = p, FLY = 1100, FADE = 900, PAD = 26, k = h / 19, d = window.devicePixelRatio || 1;
      const W = w + PAD * 2, H = h + PAD * 2, cv = document.createElement('canvas'), t = p.text.style;
      cv.style.cssText = 'position:absolute;left:-' + PAD + 'px;top:-' + PAD + 'px;width:' + W + 'px;height:' + H + 'px';
      cv.width = W * d;
      cv.height = H * d;
      p.layer.appendChild(cv);
      const g = cv.getContext('2d');
      g.scale(d, d);
      const clear = 'rgba(' + p.rgb.join(',') + ',0)';
      let dust = [], now = 0, last = 0, raf = 0;
      const mask = (x) => {
         t.webkitMaskImage = t.maskImage = 'linear-gradient(90deg,#000 ' + (x - 14 * k) + 'px,transparent ' + x + 'px)';
      };
      const step = (dt) => {
         now += dt;
         const f = Math.min(1, now / FLY), x = -12 + (w + 12 + 14 * k) * f, y = PAD + h * (.62 - .24 * f);
         if (f < 1) {
            for (let i = 0; i < 3; i++) {
               dust.push({x: PAD + x - Math.random() * 6, y: y + (Math.random() - .5) * h * .55, vx: -.012 - Math.random() * .03,
                  vy: (Math.random() - .3) * .016, r: (.5 + Math.random() * 1.1) * Math.sqrt(k), age: 0, life: 350 + Math.random() * FADE * .6});
            }
         }
         dust.forEach((q) => {
            q.age += dt;
            q.x += q.vx * dt;
            q.y += q.vy * dt;
         });
         dust = dust.filter((q) => q.age < q.life);
         mask(x);
         g.clearRect(0, 0, W, H);
         g.fillStyle = color;
         dust.forEach((q) => {
            g.globalAlpha = (1 - q.age / q.life) * .85;
            g.beginPath();
            g.arc(q.x, q.y, q.r, 0, 7);
            g.fill();
         });
         if (f < 1) {
            const X = PAD + x, L = 30 * k, tail = g.createLinearGradient(X - L, 0, X, 0), glow = g.createRadialGradient(X, y, 0, X, y, 8 * k);
            tail.addColorStop(0, clear);
            tail.addColorStop(1, color);
            g.globalAlpha = .7;
            g.fillStyle = tail;
            g.beginPath();
            g.moveTo(X - L, y + 3 * k);
            g.lineTo(X, y - 2.4 * k);
            g.lineTo(X, y + 2.4 * k);
            g.fill();
            glow.addColorStop(0, color);
            glow.addColorStop(1, clear);
            g.globalAlpha = .55;
            g.fillStyle = glow;
            g.fillRect(X - 8 * k, y - 8 * k, 16 * k, 16 * k);
            g.globalAlpha = 1;
            g.fillStyle = color;
            g.beginPath();
            g.arc(X, y, 2.4 * k, 0, 7);
            g.fill();
         }
      };
      const loop = (ts) => {
         step(last ? Math.min(40, ts - last) : 16);
         last = ts;
         raf = now < FLY + FADE ? requestAnimationFrame(loop) : 0;
      };
      mask(-20);
      raf = requestAnimationFrame(loop);
      p.cleanup = () => cancelAnimationFrame(raf);
      // the loop's clock runs slower than this one on a busy page, so leave it some room
      return FLY + FADE + 500;
   }

   /** The element's size before any CSS scaling: a live room message grows in while its name plays. */
   function size(el) {
      const r = el.getBoundingClientRect();
      return {
         width: Math.abs(r.width - el.offsetWidth) < 1 ? r.width : el.offsetWidth,
         height: Math.abs(r.height - el.offsetHeight) < 1 ? r.height : el.offsetHeight
      };
   }

   /** Plays the effect once over the element's own text, which stays in place (transparent) for links and screen readers. */
   function play(el, id) {
      const effect = EFFECTS[id], box = size(el), name = el.textContent;
      if (!effect || !el.animate || !box.width || !name) {
         return () => {};
      }
      const color = getComputedStyle(el).color, rgb = (color.match(/[\d.]+/g) || [0, 0, 0]).slice(0, 3).map(Number);
      const old = {color: el.style.color, position: el.style.position};
      const layer = document.createElement('span');
      layer.setAttribute('aria-hidden', 'true');
      layer.style.cssText = 'position:absolute;left:0;top:0;z-index:1;pointer-events:none;user-select:none;white-space:pre;width:' + box.width
         + 'px;height:' + box.height + 'px;line-height:' + box.height + 'px;color:' + color;
      const text = document.createElement('span');
      text.style.display = 'block';
      text.textContent = name;
      layer.appendChild(text);
      const p = {w: box.width, h: box.height, color, rgb, name, layer, text, cleanup: null};
      el.style.position = 'relative';
      el.style.color = 'transparent';
      el.appendChild(layer);
      let timer = 0;
      const stop = () => {
         clearTimeout(timer);
         if (p.cleanup) {
            p.cleanup();
         }
         layer.remove();
         el.style.color = old.color;
         el.style.position = old.position;
      };
      timer = setTimeout(stop, effect(p));
      stop.layer = layer;
      return stop;
   }

   function motionChosen() {
      try {
         return localStorage.getItem(MOTION_KEY) === '1';
      } catch (e) {
         return false; // storage is blocked
      }
   }

   function begin(el, w) {
      if (!window.matchMedia(REDUCED).matches || motionChosen()) {
         w.stop = play(el, w.id);
      }
   }

   /** Plays every name on screen again, except one that is still playing: focus and visibilitychange come together. */
   function replay() {
      inView.forEach((el) => {
         const w = watched.get(el);
         if (!w.stop.layer || !w.stop.layer.isConnected) {
            begin(el, w);
         }
      });
   }

   function onVisibility(entries) {
      entries.forEach((e) => {
         const w = watched.get(e.target);
         if (!w) {
            return;
         }
         if (!e.isIntersecting) {
            w.seen = false;
            inView.delete(e.target);
            w.stop();
            w.stop = () => {};
         } else if (e.intersectionRatio >= .6 && !w.seen) {
            w.seen = true;
            inView.add(e.target);
            begin(e.target, w);
         }
      });
   }

   function unwatch(el) {
      const w = watched.get(el);
      if (w) {
         observer.unobserve(el);
         watched.delete(el);
         inView.delete(el);
         w.stop();
      }
   }

   /** Plays effect id on el every time it comes into view; calling it again starts over. Returns a function that ends it. */
   function watch(el, id) {
      if (!EFFECTS[id] || typeof IntersectionObserver === 'undefined') {
         return () => {};
      }
      if (!observer) {
         observer = new IntersectionObserver(onVisibility, {threshold: [0, .6]});
         window.addEventListener('focus', replay);
         document.addEventListener('visibilitychange', () => {
            if (document.hidden) {
               inView.forEach((el) => watched.get(el).stop()); // so that coming back halfway starts over
            } else {
               replay();
            }
         });
      }
      unwatch(el);
      watched.set(el, {id, seen: false, stop: () => {}});
      observer.observe(el);
      return () => unwatch(el);
   }

   function scan(root) {
      root.querySelectorAll('[data-name-effect]').forEach((el) => watch(el, Number(el.getAttribute('data-name-effect'))));
   }

   /** The box that plays effects despite REDUCED: kept in this browser, and only shown where it makes a difference. */
   function setUpMotionChoice() {
      document.querySelectorAll('[data-name-effects-motion]').forEach((row) => {
         const box = row.querySelector('input');
         row.hidden = !window.matchMedia(REDUCED).matches;
         box.checked = motionChosen();
         box.addEventListener('change', () => {
            try {
               localStorage.setItem(MOTION_KEY, box.checked ? '1' : '0');
            } catch (e) {
               box.checked = false; // storage is blocked
            }
            replay();
         });
      });
   }

   function start() {
      setUpMotionChoice();
      scan(document);
   }

   // watch: the settings page replays a preview; scan: names a page adds after it loaded
   window.PenteNameEffects = {watch, scan};

   if (document.readyState === 'loading') {
      document.addEventListener('DOMContentLoaded', start);
   } else {
      start();
   }
})();
