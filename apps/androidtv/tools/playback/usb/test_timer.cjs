// Exercise the packaged timer with a synthetic clock and no browser or network.
const assert = require("node:assert/strict")
const fs = require("node:fs")
const vm = require("node:vm")
const html = fs.readFileSync(0, "utf8")
const controls = {}
for (const [, id] of html.matchAll(/ id="([^"]+)"/g)) {
  controls[id] = {value: "", textContent: "", blur() {}, append() {}, replaceChildren() {}}
}
controls.source.value = "lab-hls"
controls.net.value = "unknown"
controls.mode.value = "iptv-off"
let now = 0
const host = {
  window: {},
  document: {getElementById: id => controls[id], querySelectorAll: () => [], createElement: () => ({})},
  performance: {now: () => now},
  setInterval() {},
}
vm.runInNewContext(html.split("<script>")[1].split("</script>")[0], host)
function attempt(ms) {
  now += 6000
  host.begin("space")
  now += ms
  host.end("space")
}
for (const offset of [0, 15]) {
  controls.mode.value = offset === 0 ? "iptv-off" : "iptv-on"
  controls.mode.onchange()
  for (let i = 0; i < 20; i++) attempt(100 + i + offset)
  assert.equal(controls.paired.hidden, offset === 0)
}
assert.match(controls.pairedStatus.textContent, /Median \+15 ms .* p95 \+15 ms/)
assert.match(controls.offStats.textContent, /Median 109 ms .* p95 118 ms/)
controls.stall.onclick()
assert.match(controls.onStats.textContent, /Stalls 1/)
controls.fail.onclick()
assert.match(controls.pairedStatus.textContent, /attempts failed/)
controls.undo.onclick()
assert(controls.paired.hidden)
controls.source.value = "lab-ts"
controls.source.onchange()
attempt(300)
assert.match(controls.pairedStatus.textContent, /network differs/)
