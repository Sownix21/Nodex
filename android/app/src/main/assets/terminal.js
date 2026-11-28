const terminal = new Terminal({scrollback: 800, fontSize: 13, theme: {background:'#081218',foreground:'#eaf4f3',cursor:'#9ce6d7'}});
const fit = new FitAddon.FitAddon();
terminal.loadAddon(fit);
terminal.open(document.getElementById('shell'));
function fitShell() { fit.fit(); NodexTerminal.resize(terminal.cols,terminal.rows); }
function receive(base64) { terminal.write(Uint8Array.from(atob(base64), c => c.charCodeAt(0))); }
terminal.onData(data => NodexTerminal.input(data));
new ResizeObserver(fitShell).observe(document.body);
fitShell();
