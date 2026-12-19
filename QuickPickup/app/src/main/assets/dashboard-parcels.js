/* Read-only pickup items for the unified dashboard.
 * Runs in the Taobao/Cainiao combined document and in the Pinduoduo document.
 * It only reads what the official page has already rendered; it never writes
 * an order, phone number or pickup code back to a platform.
 */
(function () {
 'use strict';

 function clean(value) { return String(value == null ? '' : value).replace(/\s+/g, ' ').trim(); }
 function nodeText(node) {
  if (!node) return '';
  var parts = [];
  (function walk(current) {
   if (current.nodeType === 3) { parts.push(current.nodeValue); return; }
   if (current.nodeType !== 1 && current.nodeType !== 9 && current.nodeType !== 11) return;
   if (current.nodeType === 1 && /^(SCRIPT|STYLE|SVG|IMG|PICTURE|IFRAME)$/i.test(current.tagName || '')) return;
   for (var child = current.firstChild; child; child = child.nextSibling) walk(child);
   parts.push(' ');
  })(node);
  return clean(parts.join(' '));
 }
 function all(root, selector) { try { return Array.prototype.slice.call(root.querySelectorAll(selector)); } catch (error) { return []; } }
 function own(node, selector) { try { return node ? node.closest(selector) : null; } catch (error) { return null; } }

 function itemKey(prefix, text, fallback) {
  var compact = String(text || '').replace(/\s+/g, '');
  var matches = compact.match(/(?:[A-Za-z]{1,5}\d{8,}|\d{12,})/g) || [];
  for (var i = 0; i < matches.length; i++) {
   if (matches[i].length >= 12 && matches[i].length <= 28 && !/^\d{11}$/.test(matches[i])) {
    return 'waybill:' + matches[i].toUpperCase();
   }
  }
  return prefix + ':' + String(fallback || '').replace(/\s+/g, '').slice(0, 80);
 }

 /* Taobao/Cainiao: clone() marks official pickup-code leaves. Use the largest
  * ancestor that contains one code and still looks like a single parcel card. */
 function taobaoParcels() {
  var root = document.getElementById('parcels-content');
  if (!root) return null;
  var marks = all(root, '[data-hc-code]');
  if (!marks.length) return [];
  var stations = all(root, '[data-hc-station-icon]');
  var items = [], seen = {};
  marks.forEach(function (mark) {
   var code = clean(mark.getAttribute('data-hc-code') || mark.textContent);
   if (!code) return;
   var card = mark;
   while (card.parentElement && card.parentElement !== root) {
    var parent = card.parentElement;
    if (all(parent, '[data-hc-code]').length !== 1) break;
    var candidateText = nodeText(parent);
    if (candidateText.length > 560) break;
    card = parent;
   }
   var cardText = nodeText(card);
   var station = '';
   for (var s = 0; s < stations.length; s++) {
    if (stations[s].compareDocumentPosition && (stations[s].compareDocumentPosition(mark) & 4)) station = stations[s];
    else break;
   }
   var stationText = '';
   if (station) {
    var holder = station.parentElement;
    while (holder && holder !== root) {
     if (all(holder, '[data-hc-code]').length > 0) break;
     var holderText = nodeText(holder);
     if (holderText.length > 0 && holderText.length <= 120) stationText = holderText;
     else if (holderText.length > 120) break;
     holder = holder.parentElement;
    }
   }
   var detail = cardText;
   if (stationText && detail.indexOf(stationText) === 0) detail = detail.slice(stationText.length).trim();
   detail = clean(detail.split(code).join('')).replace(/^[·•,，:：|/-]+|[·•,，:：|/-]+$/g, '').trim();
   if (detail.length > 600) detail = detail.slice(0, 600) + '…';
   var key = itemKey('tb', cardText, code + '|' + stationText);
   if (seen[key]) return;
   seen[key] = true;
   items.push({key: key, code: code, station: stationText, detail: detail});
  });
  return items;
 }

 /* Pinduoduo: the original React DOM keeps stable field class names even
  * though the projected copy intentionally strips them. Read the original. */
 function pddParcels() {
  var source = document.getElementById('__next') || document.body;
  if (!source) return null;
  var marks = all(source, '.package-code-value');
  if (!marks.length) return [];
  var items = [], seen = {};
  marks.forEach(function (mark) {
   var code = nodeText(mark);
   if (!code) return;
   var group = own(mark, '.package-list-picking') || own(mark, '[class*="package-list-wrapper"]');
   var station = group ? nodeText(group.querySelector('.station-name')) : '';
   var card = own(mark, '[class*="package-item-details-wrapper"], [class*="package-item__"], [class*="package-item-wrap__"]');
   if (!card) {
    card = mark;
    for (var depth = 0; depth < 5 && card.parentElement && card.parentElement !== group; depth++) {
     card = card.parentElement;
     if (nodeText(card).length > 90) break;
    }
   }
   var cardText = nodeText(card);
   var detail = cardText;
   if (station) detail = detail.split(station).join('');
   detail = clean(detail.split(code).join('')).replace(/^[·•,，:：|/-]+|[·•,，:：|/-]+$/g, '').trim();
   if (detail.length > 600) detail = detail.slice(0, 600) + '…';
   var key = itemKey('pdd', cardText, code + '|' + station);
   if (seen[key]) return;
   seen[key] = true;
   items.push({key: key, code: code, station: station, detail: detail});
  });
  return items;
 }

 window.HandyCodeDashboardParcels = function () {
  try {
   if (document.documentElement && document.documentElement.hasAttribute('data-hc-parcels-only')) return null;
   if (document.getElementById('parcels-content')) return taobaoParcels();
   if (document.getElementById('__next')) return pddParcels();
  } catch (error) { return null; }
  return null;
 };
})();
