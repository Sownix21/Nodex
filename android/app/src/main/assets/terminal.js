// xterm interprets the PTY stream. Android owns the screen, font metrics and keyboard.
try {
  const term = new Terminal({allowProposedApi: true, scrollback: 1200});
  let offset = 0;
  let scheduled = false;
  let visible = true;
  let lastBase = 0;
  let cursorVisible = true;
  let previousRows = [];
  let previousCursor = "";
  term.parser.registerCsiHandler({prefix:'?', final:'l'}, params => { if(params.includes(25)) cursorVisible=false; return false; });
  term.parser.registerCsiHandler({prefix:'?', final:'h'}, params => { if(params.includes(25)) cursorVisible=true; return false; });
  function color(cell, foreground) {
    if (foreground ? cell.isFgRGB() : cell.isBgRGB()) return foreground ? cell.getFgColor() : cell.getBgColor();
    if (foreground ? cell.isFgPalette() : cell.isBgPalette()) return -2-(foreground ? cell.getFgColor() : cell.getBgColor());
    return -1;
  }
  function render() {
    scheduled = false;
    if (!visible) return;
    const buffer = term.buffer.active;
    if (offset && buffer.baseY > lastBase) offset += buffer.baseY-lastBase;
    lastBase = buffer.baseY;
    offset = Math.max(0, Math.min(buffer.baseY, offset));
    const top = buffer.baseY-offset;
    const changes = [];
    const cell = buffer.getNullCell();
    for (let y=0; y<term.rows; y++) {
      const line=buffer.getLine(top+y), runs=[];
      let run;
      if (line) for (let x=0; x<term.cols; x++) {
        const c=line.getCell(x, cell);
        if (!c) continue;
        const width=c.getWidth();
        if (!width) continue;
        const fg=color(c,true), bg=color(c,false);
        const flags=(c.isBold()?1:0)|(c.isUnderline()?2:0)|(c.isInverse()?4:0)|(c.isItalic()?8:0)|(c.isDim()?16:0);
        const value=c.isInvisible()?' ':c.getChars()||' ';
        if (!run || fg!==run[2] || bg!==run[3] || flags!==run[4] || width!==1 || run[6]) {
          run=[x,0,fg,bg,flags,'',width!==1]; runs.push(run);
        }
        run[1]+=width; run[5]+=value;
      }
      const painted = runs.filter(r=>r[3]!==-1 || (r[4]&6) || r[5].trim().length);
      const signature = JSON.stringify(painted);
      if (signature !== previousRows[y]) {
        previousRows[y] = signature;
        changes.push([y, painted]);
      }
    }
    const cursor = {x:buffer.cursorX, y:cursorVisible&&!offset?buffer.cursorY:-1,
      app:term.modes.applicationCursorKeysMode, paste:term.modes.bracketedPasteMode};
    const signature = JSON.stringify(cursor);
    if (changes.length || previousRows.length !== term.rows || signature !== previousCursor) {
      NodexTerminal.frame(JSON.stringify({...cursor, count:term.rows, changes}));
      previousCursor = signature;
    }
    previousRows.length = term.rows;
  }
  function schedule() {
    if (visible && !scheduled) {scheduled=true; setTimeout(render,16);}
  }
  window.setTerminalVisible=show=>{visible=show;if(show)schedule();};
  window.fitShell=(cols,rows)=>{if(cols>0 && rows>0 && (cols!==term.cols || rows!==term.rows)){term.resize(cols,rows);NodexTerminal.resize(cols,rows);schedule();}};
  window.scrollShell=delta=>{offset=Math.max(0,Math.min(term.buffer.active.baseY,offset+delta));schedule();};
  window.receive=data=>term.write(Uint8Array.from(atob(data),c=>c.charCodeAt(0)),()=>{
    NodexTerminal.acknowledged();
    schedule();
  });
  term.onData(data=>NodexTerminal.input(data));
  NodexTerminal.ready();
} catch(error) { NodexTerminal.failed(String(error)); }
