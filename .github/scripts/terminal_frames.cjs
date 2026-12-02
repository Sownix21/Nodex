// Exercise the production xterm bridge without requiring an Android emulator.
const assert = require('node:assert/strict');
const { Terminal } = require('../../frontend/node_modules/@xterm/xterm');
const { setTimeout: delay } = require('node:timers/promises');

global.window = global;
global.Terminal = Terminal;
let rows = [], updates = [], acknowledged;
global.NodexTerminal = {
  ready() {}, resize() {}, input() {}, failed(message) { throw Error(message); },
  acknowledged() { acknowledged(); },
  frame(frame) {
    const { changes, count } = JSON.parse(frame);
    rows.length = count;
    for (const [index, runs] of changes) rows[index] = runs;
    updates.push(changes.length);
  }
};
require('../../android/app/src/main/assets/terminal.js');
const line = i => rows[i].map(run => run[5]).join('').trimEnd();
async function write(bytes) {
  await new Promise(resolve => {
    acknowledged = resolve;
    receive(Buffer.from(bytes).toString('base64'));
  });
}
async function until(check) {
  for (let n = 0; n < 80; n++) {
    if (check()) return;
    await delay(10);
  }
  assert.ok(check(), 'terminal frame timeout');
}
(async () => {
  fitShell(80,24);
  await write('first\r\nsecond');
  await until(()=>rows[1] && line(1)==='second');
  updates = [];
  await write('\x1b[2;1H\x1b[31mSecond\x1b[0m');
  await until(()=>line(1)==='Second');
  assert.deepEqual(updates,[1]);
  assert.equal(line(0), 'first');
  assert.equal(rows[1][0][2], -3); // ANSI red
  setTerminalVisible(false);
  const glyph = Buffer.from('界');
  await write('\r\n');
  await write(glyph.subarray(0,1));
  await write(glyph.subarray(1));
  await delay(40);
  assert.equal(updates.length,1);
  setTerminalVisible(true);
  await until(()=>line(2)==='界');
  await write('\x1b[2J\x1b[Hreset');
  await until(()=>line(0)==='reset' && line(2)==='');
  fitShell(40,10);
  await until(()=>rows.length===10);
  console.log('Passed terminal row updates, ANSI colour, split UTF-8, hidden output, erase and resize');
})().catch(err=>{ console.error(err); process.exitCode=1; });
