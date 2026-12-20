// Our Place Craft: совместимость Industrial Upgrade с More Mekanism Processing.
// MMP подхватывает материалы по общим тегам c:*. У IU алюминий записан как
// "aluminium", а бор как "bor", а MMP ищет "aluminum" и "boron".
// Скрипт только ДОБАВЛЯЕТ теги и ничего не удаляет и не меняет в рецептах.

const OPC_TAG_ALIASES = [
  // [имя у IU, имя, которое ждёт MMP/Mekanism, список видов тегов]
  ['aluminium', 'aluminum', ['ores', 'raw_materials', 'ingots', 'dusts', 'nuggets', 'storage_blocks']],
  ['bor', 'boron', ['ores']]
]

ServerEvents.tags('item', event => {
  OPC_TAG_ALIASES.forEach(([from, to, kinds]) => {
    kinds.forEach(kind => {
      event.add(`c:${kind}/${to}`, `#c:${kind}/${from}`)
    })
  })
})

ServerEvents.tags('block', event => {
  OPC_TAG_ALIASES.forEach(([from, to, kinds]) => {
    if (kinds.includes('ores')) event.add(`c:ores/${to}`, `#c:ores/${from}`)
    if (kinds.includes('storage_blocks')) event.add(`c:storage_blocks/${to}`, `#c:storage_blocks/${from}`)
  })
})
