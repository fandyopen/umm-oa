// uni-i18n documents global.getLocale as its mini-program fallback. Webpack 5's
// ProvidePlugin eagerly imports `uni` for the optional guard, creating uni -> i18n
// -> uni before the ESM default export exists. Use the SDK fallback on WeChat.
module.exports = function (source) {
  const optionalUni = /if\s*\(typeof uni !== 'undefined' && uni\.getLocale\)\s*\{\s*return uni\.getLocale\(\);\s*\}/
  if (!optionalUni.test(source)) throw new Error('uni-i18n locale initialization changed; review the WeChat compatibility loader')
  return source.replace(optionalUni, '/* Mini program: use global.getLocale / wx locale fallback below. */')
}
