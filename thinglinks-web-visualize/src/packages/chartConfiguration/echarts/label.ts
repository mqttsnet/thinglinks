export const labelConfig = {
  position: [
    {
      get label() {
        return window['$t']('ui.labelOuter')
      },
      value: 'outside'
    },
    {
      get label() {
        return window['$t']('ui.inside')
      },
      value: 'inside'
    },
    {
      get label() {
        return window['$t']('ui.center')
      },
      value: 'center'
    }
  ]
}
