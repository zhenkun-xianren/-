// Run the actual phone view logic without Android. Drawing and device APIs are stubs.
const fs = require('node:fs')
const path = require('node:path')
const assert = require('node:assert/strict')
const vm = require('node:vm')
const html = fs.readFileSync(path.join(__dirname, 'app/src/main/assets/radar.html'), 'utf8')
const code = html.slice(html.lastIndexOf('<script>') + 8, html.lastIndexOf('</script>'))
const nodes = new Map()
const noop = () => {}
const rendered = []
const ctx = new Proxy({
  createRadialGradient: () => ({addColorStop: noop}),
  createLinearGradient: () => ({addColorStop: noop}),
  fillText: t => rendered.push(t)
}, {get: (target,key) => target[key] ?? noop})
const make = () => ({classList:{toggle:noop}, style:{}, addEventListener:noop, setAttribute:noop,
  getContext:()=>ctx, toDataURL:()=>'', textContent:'', innerHTML:''})
function node(id) {
  if (!nodes.has(id)) nodes.set(id, make())
  return nodes.get(id)
}
let buzz = 0
const env = {
  document:{getElementById:node, createElement:make, querySelector:()=>null},
  Monitor:{buzz:()=>buzz++}, setInterval:noop, addEventListener:noop
}
env.window = env
vm.runInNewContext(code,env)
vm.runInNewContext('base=linkBase=0',env)
const live = {demo:false, ids:[1,2,3,4], boardHold:2, pts:[[3,7,0,2,0,1,true]]}
env.acceptFrame(live)
assert.match(node('sync').textContent,/静车优化 2 秒/)
assert.equal(node('sync').hidden,false)
assert.match(node('selected').textContent,/左雷达.*#7.*疑似人·暂留/)
assert.match(node('list').innerHTML,/疑似人·暂留/)
assert.ok(rendered.some(t => t.includes('疑似人·暂留')))
assert.equal(buzz,0)
env.acceptFrame({...live,boardHold:255,pts:[[3,7,0,2,0,1,false,true]]})
assert.match(node('selected').textContent,/疑似人/)
assert.doesNotMatch(node('selected').textContent,/暂留|停留/)
env.acceptFrame({...live,boardHold:255})
assert.match(node('sync').textContent,/静车持续跟踪/)
assert.match(node('selected').textContent,/疑似人·停留/)
assert.match(node('list').innerHTML,/疑似人·停留/)
assert.ok(rendered.some(t => t.includes('疑似人·停留')))
env.acceptFrame({...live,boardHold:255,pts:[]})
assert.doesNotMatch(node('selected').textContent,/疑似人/)
env.acceptFrame({...live,boardHold:255,pts:[[3,9,0,2,0,1,false,false,true]]})
assert.match(node('selected').textContent,/#9.*疑似人·重现/)
assert.match(node('list').innerHTML,/疑似人·重现/)
assert.equal(buzz,0)
env.acceptFrame({...live,pts:[[3,7,0,2,0,0,false]],boardHold:0})
assert.match(node('selected').textContent,/固定物/)
assert.match(node('sync').textContent,/原判显示/)
env.acceptFrame({...live,pts:[[3,7,0,2,1,1,false]]})
assert.equal(buzz,1)
env.acceptFrame({demo:false,ids:[0],pts:[[0,3,0,4,3,2]]})
assert.equal(node('sync').hidden,true)
assert.match(node('selected').textContent,/前雷达.*疑似车/)
env.lost('超时')
assert.equal(node('sync').hidden,true)
assert.doesNotMatch(node('selected').textContent,/#7|疑似人/)
console.log('PASS: live board labels, plot, list, notification isolation, legacy and disconnect')
