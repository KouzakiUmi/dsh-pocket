// DSH Pocket's pixel whale. Drawn here on a 32-pixel grid, no external artwork.
// From app/: npm install --no-package-lock --ignore-scripts --no-save @resvg/resvg-js@2.6.2
// node tool/make_pocket_art.cjs && python3 tool/make_brand_mark.py
const { writeFileSync, mkdirSync } = require('node:fs');
const { join } = require('node:path');
const app = join(__dirname, '..');
const res = join(app, 'android/app/src/main/res');
const assets = join(app, 'assets/pocket');
const masters = join(app, 'assets/brand');
const write = (dir, name, data) => writeFileSync(join(dir, name), data);
const svg = (content,box='0 0 108 108')=>'<svg xmlns="http://www.w3.org/2000/svg" viewBox="'+box+'">\n'+content+'\n</svg>\n';

const navy = ['#143B5C', '#06152C'];
const themes = {
  '': [navy, 'dark'],
  '_night': [['#132843', '#020918'], 'dark'],
  '_frost': [['#F5FFFF', '#C9E8E8'], 'light'],
  '_ink': [['#292B30', '#0D0E11'], 'mono'],
};
const palettes = {
  dark:  {o:'#061930', b:'#1968A5', d:'#123F79', h:'#48ADE7', w:'#FFF3D2', a:'#75F3F3', s:'#FFC554',
          p:'#FF8A58', r:'#D9543E', k:'#9A3447', l:'#FFBC7B', f:'#FF9280', e:'#06162D', g:'#FFFFFF'},
  light: {o:'#112540', b:'#1263A0', d:'#123F79', h:'#48ADE7', w:'#FFF3D2', a:'#009EBD', s:'#DB7727',
          p:'#FF8A58', r:'#D9543E', k:'#9A3447', l:'#FFBC7B', f:'#FF9280', e:'#06162D', g:'#FFFFFF'},
  mono: {m:'#F5F7FB'},
};

// Inclusive pixel coordinates. The two flippers drape over the pocket welt.
function sprite({blink=false, spout=true}={}) {
  const rows = Array.from({length:32},()=>Array(32).fill('.'));
  const rect = (c,x,y,right=x,bottom=y) => {
    for(let i=y;i<=bottom;i++) rows[i].fill(c,x,right+1);
  };
  const stripe = (c,y,edges) => edges.forEach(([a,b],i)=>rect(c,a,y+i,b));
  if(spout) {
    rect('a',13,4,14,6);
    rect('a',11,2,12,3); rect('a',8,1,11,2); rect('a',7,2,8,3);
    rect('a',15,2,16,3); rect('a',16,0,19,1); rect('a',19,1,20,2);
    rect('g',16,0,17,0); rect('g',9,1,10,1);
  }
  // Spark and loose drops.
  rect('s',24,3,24,7); rect('s',22,5,26,5); rect('w',24,5);
  rect('a',3,7,4,8);
  // Tail peeking from behind the right cheek.
  stripe('o',9,[[29,30],[27,31],[26,31],[24,30],[24,30],[24,29],[24,28]]);
  stripe('b',10,[[29,30],[28,30],[27,29],[26,29],[25,28],[25,27]]);
  rect('h',29,10,30,10);
  // Deep blue, round head with a broad reflected light on the forehead.
  stripe('o',5,[[11,18],[8,21],[6,23],[5,24],[4,25],[3,26],[3,26]]);
  rect('o',2,12,27,17); rect('o',3,18,26,20);
  stripe('h',6,[[11,18],[8,21],[6,23],[5,24],[4,25],[4,25]]);
  stripe('b',7,[[12,18],[9,21],[7,23],[6,24],[5,25]]);
  rect('b',3,12,26,17);
  rect('h',3,12,4,13); rect('a',8,8,10,8); rect('a',7,9,8,9);
  rect('d',24,11,25,15); rect('d',25,12,26,17);
  stripe('w',14,[[12,17],[9,20],[6,23],[4,25],[4,25]]);
  rect('w',6,19,24,20);
  // Eyes, smile and blush.
  for (const x of [7,20]) {
    if(blink) rect('e',x-1,13,x+2,13);
    else { rect('e',x,11,x+2,14); rect('g',x,11); }
    rect('f',x-1,15,x+1,15);
  }
  rect('e',12,15); rect('e',13,16,16,16); rect('e',17,15);
  // Folded orange canvas with a gold snap and cream running stitches.
  rect('o',2,19,29,21); rect('o',3,22,28,25);
  stripe('o',26,[[4,27],[5,26],[7,24],[9,22],[11,20],[13,18]]);
  rect('l',3,20,28,20); rect('p',3,21,28,21);
  rect('k',4,22,27,22); rect('r',4,23,27,25);
  stripe('r',26,[[5,26],[6,25],[8,23],[10,21],[12,19]]);
  rect('p',5,23,25,24);
  stripe('p',25,[[6,24],[7,23],[9,21],[11,19],[13,17]]);
  for (const [x,y] of [[5,24],[8,26],[12,28],[18,28],[22,26],[25,24]]) rect('w',x,y,x+1,y);
  rect('k',14,22,17,25); rect('s',15,22,16,24); rect('w',15,22,16,22);
  for (const x of [4,22]) {
    stripe('o',17,[[x+1,x+4],[x,x+5],[x,x+5],[x,x+5],[x+1,x+4],[x+2,x+3]]);
    rect('b',x+1,18,x+4,20); rect('h',x+1,18,x+3,18); rect('d',x+2,21,x+3,21);
  }
  return rows;
}

// Coalesce aligned runs down each column into single rectangles.
function blocks(rows) {
  const result = {};
  let last = {};
  rows.forEach((row,y)=>{
    const active = {};
    for(let x=0;x<row.length;) {
      const c=row[x], left=x++;
      while(row[x]===c) x++;
      if(c==='.') continue;
      const key=[c,left,x].join(':');
      if(last[key]) { active[key]=last[key]; active[key][3]++; }
      else { active[key]=[left,y,x-left,1]; (result[c]??=[]).push(active[key]); }
    }
    last=active;
  });
  return result;
}
function pixelLayers(options={}) {
  const rows=sprite(options);
  if(options.theme!=='mono') return blocks(rows);
  return blocks(rows.map((row,y)=>row.map((c,x)=>{
    if('.ek'.includes(c) || (c==='o' && !(x>=24 && y>=9 && y<=15)) || (c==='w' && y>=24)) return '.';
    return 'm';
  })));
}
function pixelPath(rects,scale=1,start=0) {
  return rects.map(([x,y,w,h])=>'M'+(start+x*scale)+' '+(start+y*scale)+'h'+w*scale+'v'+h*scale+'h-'+w*scale+'Z').join('');
}

// The launcher's 72-unit crop is centred on the 108-unit adaptive canvas.
// One sprite pixel spans two canvas units.
function glyph(theme, options={}) {
  const paths = Object.entries(pixelLayers({...options,theme})).map(([id,rects])=>
    '<path id="'+id+'" fill="'+palettes[theme][id]+'" d="'+pixelPath(rects,2,22)+'"/>');
  return '<g shape-rendering="crispEdges">\n'+paths.join('\n')+'\n</g>';
}
function plate(bg, round=false) {
  const shape = round ? '<circle cx="54" cy="54" r="36"' : '<rect x="18" y="18" width="72" height="72" rx="17"';
  return '<defs><linearGradient id="tile" gradientUnits="userSpaceOnUse" x1="24" y1="18" x2="84" y2="90">'
    + '<stop offset="0" stop-color="'+bg[0]+'"/><stop offset="1" stop-color="'+bg[1]+'"/></linearGradient></defs>\n'
    + shape+' fill="url(#tile)"/>\n';
}
function generate() {
  const { Resvg } = require('@resvg/resvg-js');
  const png = (source,width)=>new Resvg(source,{fitTo:{mode:'width',value:width}}).render().asPng();
  for (const dir of [assets, masters]) mkdirSync(dir, { recursive: true });
  for (const theme of Object.keys(palettes)) write(masters,'glyph-'+theme+'.svg',svg(glyph(theme)));
  write(masters,'tile.svg',svg(plate(navy)+glyph('dark'),'18 18 72 72'));
  for (const [variant,[bg,theme]] of Object.entries(themes)) {
    const id='ic_launcher'+variant;
    write(join(res,'drawable'),id+'_background.xml',
      '<?xml version="1.0" encoding="utf-8"?>\n'
      +'<vector xmlns:android="http://schemas.android.com/apk/res/android" xmlns:aapt="http://schemas.android.com/aapt"\n'
      +'    android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108">\n'
      +'    <path android:pathData="M0,0h108v108h-108z">\n'
      +'        <aapt:attr name="android:fillColor">\n'
      +'            <gradient android:startX="24" android:startY="18" android:endX="84" android:endY="90"\n'
      +'                android:startColor="'+bg[0]+'" android:endColor="'+bg[1]+'" />\n'
      +'        </aapt:attr>\n    </path>\n</vector>\n');
    for(const [density,factor] of Object.entries({mdpi:1,hdpi:1.5,xhdpi:2,xxhdpi:3,xxxhdpi:4})) {
      const folder=join(res,'mipmap-'+density);
      write(folder,id+'_foreground.png',png(svg(glyph(theme)),108*factor));
      for(const round of [false,true]) {
        const source=svg(plate(bg,round)+glyph(theme),'18 18 72 72');
        write(folder,id+(round?'_round':'')+'.png',png(source,48*factor));
      }
    }
  }
  const mask=pixelLayers({theme:'mono'}).m;
  for(const [id,dp,edge] of [['ic_launcher_monochrome',108,108],['ic_stat_dsh',24,72]]) {
    const outline=pixelPath(mask,2,(edge-64)/2);
    write(join(res,'drawable'),id+'.xml','<?xml version="1.0" encoding="utf-8"?>\n'
      +'<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
      +'    android:width="'+dp+'dp" android:height="'+dp+'dp" android:viewportWidth="'+edge+'" android:viewportHeight="'+edge+'">\n'
      +'    <path android:fillColor="#FFFFFFFF" android:pathData="'+outline+'" />\n</vector>\n');
  }
  for(const [name,accent] of [['star','#FFC858'],['month','#68FADD']]) {
    const spark='<path d="M85 6h6v9h6v6h9v6h-9v6h-6v9h-6v-9h-6v-6h-9v-6h9v-6h6Z" fill="'+accent+'" stroke="#133650" stroke-width="2"/>';
    write(assets,name+'.png',png(svg(plate(navy)+glyph('dark',{blink:name==='month'})+spark),576));
  }
  // The chat indicator is a white mask. Level 1 is still; active levels bob and blink.
  const levels = [];
  for(const [level,frames,frameMs] of [[1,1,0],[2,24,30],[3,24,20],[4,36,20]]) {
    let content='';
    for(let n=0;n<frames;n++){
      const phase=n/frames;
      const delta=Math.round(2*Math.sin(2*Math.PI*phase));
      const x=120*(n%6)+28, y=96*Math.floor(n/6)+16+delta;
      const image=pixelLayers({theme:'mono',blink:phase>0.8 && phase<0.9,spout:phase<0.75});
      content+='<path fill="#fff" transform="translate('+x+' '+y+')" d="'+pixelPath(image.m,2)+'"/>';
    }
    const image='activity_'+level+'.png';
    write(assets,image,png(svg(content,'0 0 720 '+96*Math.ceil(frames/6)),720));
    levels.push({level,image,frames,frameMs});
  }
  write(assets,'activity.json',JSON.stringify({frameWidth:120,frameHeight:96,columns:6,levels},null,2)+'\n');
}
if (require.main===module) generate();
