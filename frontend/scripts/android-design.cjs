// Generate native Android resources from the same artwork and CSS palette as the desktop app.
const fs = require('node:fs');
const path = require('node:path');
const React = require('react');
const { renderToStaticMarkup } = require('react-dom/server');
const lucide = require('lucide-react');
const out = process.argv[2];
const write = (dir, name, body) => {
  fs.mkdirSync(path.join(out, dir), {recursive: true});
  fs.writeFileSync(path.join(out, dir, name), body);
};
const icons = ["Plus","ArrowLeft","PanelLeft","Code","FolderPlus","FileText","Server","ArrowUp","Folder","FolderOpen","LayoutGrid","History","Network","Box","Cpu","Ellipsis","EllipsisVertical","FilePlus","Bell","MemoryStick","RefreshCw","Clock","Search","Settings","Share2","ShieldCheck","Activity","HardDrive","Terminal","FileUp","Wifi","ListTree"];
function outline(tag, a) {
  const {x=0,y=0,width:w,height:h,rx=0} = a;
  switch (tag) {
    case 'path': return a.d;
    case 'line': return `M${a.x1},${a.y1} L${a.x2},${a.y2}`;
    case 'circle': return `M${a.cx-a.r},${a.cy}a${a.r},${a.r} 0 1,0 ${2*a.r},0a${a.r},${a.r} 0 1,0 ${-2*a.r},0z`;
    case 'rect': return `M${+x+ +rx},${y} h${w-2*rx}q${rx},0 ${rx},${rx}v${h-2*rx}q0,${rx} -${rx},${rx}h-${w-2*rx}q-${rx},0 -${rx},-${rx}v-${h-2*rx}q0,-${rx} ${rx},-${rx}z`;
    case 'polygon': case 'polyline': return 'M'+a.points.trim().split(/\s+/).join(' L')+(tag==='polygon'?'z':'');
    default: throw Error('Unsupported icon shape '+tag);
  }
}
for (const icon of icons) {
  const svg = renderToStaticMarkup(React.createElement(lucide[icon]));
  const shapes = [...svg.matchAll(/<(path|line|circle|rect|polygon|polyline)\b([^>]*)>/g)].map(([,tag,attrs])=>{
    const attributes = Object.fromEntries([...attrs.matchAll(/([\w-]+)="([^"]*)"/g)].map(m=>[m[1],m[2]]));
    return '<path android:strokeColor="#ffffff" android:strokeWidth="1.8" android:strokeLineJoin="round" android:strokeLineCap="round" android:pathData="'+outline(tag,attributes)+'"/>';
  });
  if (!shapes.length) throw Error('Empty icon '+icon);
  write('drawable','glyph_'+icon.toLowerCase()+'.xml','<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="24dp" android:height="24dp" android:viewportWidth="24" android:viewportHeight="24">'+shapes.join('')+'</vector>');
}
write('drawable-nodpi','nodex_brand.png',fs.readFileSync(path.join(__dirname,'../src/assets/images/logo-universal.png')));
