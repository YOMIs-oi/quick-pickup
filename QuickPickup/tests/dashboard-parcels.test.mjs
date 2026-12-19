import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {runInNewContext} from 'node:vm';
import {parseHTML} from 'linkedom';

const script = readFileSync(new URL('../app/src/main/assets/dashboard-parcels.js', import.meta.url), 'utf8');

function extract(html) {
    const {window, document} = parseHTML(html);
    runInNewContext(script, {window, document});
    return JSON.parse(JSON.stringify(window.HandyCodeDashboardParcels()));
}

// Synthetic Taobao projection: clone() would have marked the large code leaf
// and the station glyph. Text is fake and contains no real parcel or person.
const taobao = extract(`<html><body><div id="parcels-content"><div>
 <div><svg data-hc-station-icon></svg><span>示例大学东区驿站</span></div>
 <div><div><span data-hc-code="1-2-3456">1-2-3456</span><span>今日到站</span>
 <span>测试收件人 138****0000</span><span>示例快递 TEST0000000001</span></div></div>
</div></div></body></html>`);
assert.equal(taobao.length, 1);
assert.equal(taobao[0].code, '1-2-3456');
assert.equal(taobao[0].station, '示例大学东区驿站');
assert.match(taobao[0].detail, /示例快递 TEST0000000001/);
assert.ok(!taobao[0].detail.includes('1-2-3456'));
assert.equal(taobao[0].key, 'waybill:TEST0000000001');

// The same waybill in Pinduoduo's source DOM produces the same dedupe key,
// even though its original React classes are stripped from the projection.
const pdd = extract(`<html><body><div id="__next"><div class="package-list-picking">
 <div class="station-name">示例大学东区驿站</div><div class="package-item-details-wrapper">
 <div class="package-code"><span class="package-code-label">取件码</span><span class="package-code-value">6-5-4321</span></div>
 <div class="package-shipping-name"><span class="package-shipping-name-text">示例快递 TEST0000000001</span></div>
 <div>测试收件人 138****0000</div></div></div></div></body></html>`);
assert.equal(pdd.length, 1);
assert.equal(pdd[0].station, '示例大学东区驿站');
assert.equal(pdd[0].code, '6-5-4321');
assert.match(pdd[0].detail, /示例快递/);
assert.equal(pdd[0].key, taobao[0].key);

// Cainiao's read-only secondary projection is not a second parcel source.
const secondary = extract(`<html data-hc-parcels-only><body><div id="parcels-content">
 <div data-hc-code="1-1-1001">1-1-1001</div></div></body></html>`);
assert.equal(secondary, null);

// An unloaded or empty official list returns an empty array, not a crash.
assert.deepEqual(extract('<html><body><div id="parcels-content"></div></body></html>'), []);
assert.deepEqual(extract('<html><body><div id="__next"></div></body></html>'), []);
console.log('PASS: unified parcel extraction, source-agnostic waybill keys, and read-only boundaries');
