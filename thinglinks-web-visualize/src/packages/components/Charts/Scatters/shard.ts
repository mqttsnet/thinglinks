export const ScatterEffectTypeEnumList = [
  {
    get label() {
      return window['$t']('ui.scatterNormal')
    },
    value: 'scatter'
  },
  {
    get label() {
      return window['$t']('ui.scatterEffect')
    },
    value: 'effectScatter'
  }
]

export const SymbolEnumList = [
  {
    get label() {
      return window['$t']('ui.circle')
    },
    value: 'circle'
  },
  {
    get label() {
      return window['$t']('ui.squareShape')
    },
    value: 'rect'
  },
  {
    get label() {
      return window['$t']('ui.roundRect')
    },
    value: 'roundRect'
  },
  {
    get label() {
      return window['$t']('ui.triangle')
    },
    value: 'triangle'
  },
  {
    get label() {
      return window['$t']('ui.diamond')
    },
    value: 'diamond'
  },
  {
    get label() {
      return window['$t']('ui.drop')
    },
    value: 'pin'
  },
  {
    get label() {
      return window['$t']('ui.arrow')
    },
    value: 'arrow'
  },
  {
    get label() {
      return window['$t']('ui.none')
    },
    value: 'none'
  }
]
