// SPDX-FileCopyrightText: 2026 CikeSeven
// SPDX-License-Identifier: MIT
// CSS and WebView scripts from 147aa2cb0 app/lib/ui/chat/dsh_ui/dsh_ui_app_document.dart.
package io.github.kouzakiumi.dsh_pocket.chat

internal const val appBaseStyle = """font:15px/1.55 var(--dsh-font);-webkit-text-size-adjust:100%;-webkit-tap-highlight-color:transparent}:where(*,*::before,*::after){box-sizing:border-box}:where(body){margin:0;padding:var(--dsh-pad)}:where(h1,h2,h3,h4){margin:0 0 .5em;line-height:1.3;font-weight:600}:where(h1){font-size:1.3em}:where(h2){font-size:1.15em}:where(h3,h4){font-size:1em}:where(p,ul,ol){margin:0 0 .75em}:where(a){color:var(--dsh-accent)}:where(small){color:var(--dsh-text-2)}:where(button,input,select,textarea){font:inherit;color:inherit}:where(button){border:0;border-radius:999px;padding:.5em 1.1em;background:var(--dsh-accent);color:var(--dsh-on-accent);font-weight:500;touch-action:manipulation;transition:transform .09s,opacity .16s}:where(button:active){transform:scale(.97)}:where(button:disabled){opacity:.4}:where(input:not([type=range],[type=checkbox],[type=radio],[type=color]),select,textarea){border:1px solid var(--dsh-border);border-radius:10px;padding:.5em .75em;background:var(--dsh-surface);outline:none}:where(input,select,textarea):focus-visible{border-color:var(--dsh-accent)}:where(input[type=range],input[type=checkbox],input[type=radio],progress){accent-color:var(--dsh-accent)}:where(table){border-collapse:collapse}:where(th,td){padding:.4em .6em;border-bottom:1px solid var(--dsh-border);text-align:left}:where(hr){border:0;border-top:1px solid var(--dsh-border)}:where(code,pre,kbd){font-family:var(--dsh-mono);font-size:.9em}:where(img,svg,video){max-width:100%}"""

internal const val appReporter = """
(function(){var K="\u2063dshapp:__NONCE__:",say=console.debug.bind(console),raf=requestAnimationFrame.bind(window);
function tell(k,v){try{say(K+k+":"+v)}catch(_){}}
var seen={},errors=0;
function fail(m){if(seen[m]||errors>=10)return;seen[m]=1;errors++;tell("e",m)}
var spent=0,since=0;
function room(){var now=Date.now();if(now-since>1000){since=now;spent=0}return ++spent<=40}
["log","info","warn","debug","error"].forEach(function(k){var f=console[k];if(f)console[k]=function(){if(room())return f.apply(console,arguments)}});
function str(v){try{return v&&v.message?String(v.message):String(v)}catch(_){return "?"}}
addEventListener("error",function(e){var t=e.target;
if(t&&t!==window&&(t.src||t.href)){fail("Failed to load "+String(t.tagName).toLowerCase()+" "+(t.src||t.href));return}
var m=e.message||str(e.error);if(e.lineno)m+=" (line "+e.lineno+")";fail(m);e.preventDefault()},true);
addEventListener("unhandledrejection",function(e){fail("Unhandled rejection: "+str(e.reason));e.preventDefault()});
window.open=function(){return null};
var last=-1,queued=false;
function measure(){var d=document.documentElement,b=document.body,h=d.getBoundingClientRect().height;
if(b){var s=getComputedStyle(b);h=Math.max(h,b.scrollHeight+(parseFloat(s.marginTop)||0)+(parseFloat(s.marginBottom)||0))}
return Math.ceil(h)}
function queue(){if(queued)return;queued=true;raf(function(){queued=false;var h=measure();
if(Math.abs(h-last)>=1){last=h;tell("h",h)}})}
function watch(){queue();if(window.ResizeObserver){var r=new ResizeObserver(queue);r.observe(document.documentElement);
if(document.body)r.observe(document.body)}if(document.fonts&&document.fonts.ready)document.fonts.ready.then(queue)}
if(document.readyState==="loading")addEventListener("DOMContentLoaded",watch);else watch();
addEventListener("resize",queue);
addEventListener("load",function(){queue();raf(function(){raf(function(){tell("p",1)})})});
})();
(function(W,D){var Q=__HIDDEN__,N=1,T={},F={},M=[],sT=W.setTimeout,cT=W.clearTimeout,sI=W.setInterval,cI=W.clearInterval,
rA=W.requestAnimationFrame,cA=W.cancelAnimationFrame,P=Object.getOwnPropertyDescriptor(Document.prototype,"hidden");
function real(){try{return!!(P&&P.get&&P.get.call(D))}catch(_){return false}}
function hid(){return Q||real()}
function code(f){return typeof f==="function"?f:function(){(0,eval)(String(f))}}
function rest(a){return Array.prototype.slice.call(a,2)}
function fire(id,t){if(T[id]!==t)return;if(Q){t.d=1;return}t.d=0;if(t.i)t.at=Date.now();else delete T[id];t.f.apply(W,t.a)}
function later(id,t){sT.call(W,function(){fire(id,t)},0)}
function arm(id,t){t.n=sI.call(W,function(){fire(id,t)},t.ms)}
W.setTimeout=function(f,ms){var id=N++,t={f:code(f),a:rest(arguments)};T[id]=t;t.n=sT.call(W,function(){fire(id,t)},ms);return id};
W.setInterval=function(f,ms){var id=N++,t={f:code(f),a:rest(arguments),ms:Math.max(+ms||0,0),i:1,at:Date.now()};T[id]=t;
if(!Q)arm(id,t);return id};
W.clearTimeout=W.clearInterval=function(id){var t=T[id];if(!t)return;delete T[id];if(t.n!=null)(t.i?cI:cT).call(W,t.n)};
function frame(id,f){f.n=rA.call(W,function(ts){if(F[id]!==f)return;if(Q){f.n=null;return}delete F[id];f.cb(ts)})}
W.requestAnimationFrame=function(cb){var id=N++,f={cb:cb};F[id]=f;if(!Q)frame(id,f);return id};
W.cancelAnimationFrame=function(id){var f=F[id];if(!f)return;delete F[id];if(f.n!=null)cA.call(W,f.n)};
try{Object.defineProperty(D,"hidden",{configurable:true,get:hid});
Object.defineProperty(D,"visibilityState",{configurable:true,get:function(){return hid()?"hidden":"visible"}})}catch(_){}
function changed(){var e;try{e=new Event("visibilitychange",{bubbles:true})}catch(_){e=D.createEvent("Event");
e.initEvent("visibilitychange",true,false)}D.dispatchEvent(e)}
function media(q){var i,m;if(q){M=[];m=D.querySelectorAll("audio,video");for(i=0;i<m.length;i++)if(!m[i].paused){m[i].pause();M.push(m[i])}}
else{for(i=0;i<M.length;i++){try{var p=M[i].play();if(p&&p.catch)p.catch(function(){})}catch(_){}}M=[]}}
function quiet(q){q=!!q;if(q===Q)return;var was=hid(),now=Date.now(),id,t;Q=q;
for(id in T){t=T[id];if(t.i){if(q){if(t.n!=null)cI.call(W,t.n);t.n=null}else{arm(id,t);if(now-t.at>=t.ms)later(id,t)}}
else if(!q&&t.d)later(id,t)}
if(!q)for(id in F)if(F[id].n==null)frame(id,F[id]);
try{media(q)}catch(_){}if(hid()!==was)changed()}
Object.defineProperty(W,"__dshApp",{value:{quiet:quiet}});
})(window,document);"""
