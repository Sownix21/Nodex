try {
  const term = new Terminal({screenReaderMode: true, scrollback: 1200, fontSize: 13, cursorBlink: true, theme: {background:'#081218',foreground:'#eaf4f3',cursor:'#9ce6d7'}});
  const fit = new FitAddon.FitAddon();
  term.loadAddon(fit);
  const element = document.getElementById('shell');
  term.open(element);
  window.fitShell = () => {
    if (element.clientWidth < 64 || element.clientHeight < 36) return;
    fit.fit();
    NodexTerminal.resize(term.cols, term.rows);
  };
  window.receive = data => term.write(Uint8Array.from(atob(data), c => c.charCodeAt(0)));
  term.onData(data => NodexTerminal.input(data));
  window.focusShell = () => term.focus();
  element.addEventListener('click', window.focusShell);
  new ResizeObserver(window.fitShell).observe(element);
  window.fitShell();
  NodexTerminal.ready();
} catch (error) { NodexTerminal.failed(String(error)); }
