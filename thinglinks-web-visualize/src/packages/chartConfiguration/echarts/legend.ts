export const legendConfig = {
  // X轴位置
  lengendX: [
    {
      get label() {
        return window['$t']('ui.alignLeft')
      },
      value: 'left'
    },
    {
      get label() {
        return window['$t']('ui.alignCenter')
      },
      value: 'center'
    },
    {
      get label() {
        return window['$t']('ui.alignRight')
      },
      value: 'right'
    }
  ],
  // y轴位置
  lengendY: [
    {
      get label() {
        return window['$t']('ui.alignTop')
      },
      value: 'top'
    },
    {
      get label() {
        return window['$t']('ui.alignCenter')
      },
      value: 'center'
    },
    {
      get label() {
        return window['$t']('ui.alignBottom')
      },
      value: 'bottom'
    }
  ],
  // 排列方向
  orient: [
    {
      get label() {
        return window['$t']('ui.horizontal')
      },
      value: 'horizontal'
    },
    {
      get label() {
        return window['$t']('ui.vertical')
      },
      value: 'vertical'
    }
  ],
  // 形状
  shape: [
    {
      get label() {
        return window['$t']('ui.circle')
      },
      value: 'circle'
    },
    {
      get label() {
        return window['$t']('ui.square')
      },
      value: 'rect'
    },
    {
      get label() {
        return window['$t']('ui.roundedSquare')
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
        return window['$t']('ui.pinShape')
      },
      value: 'pin'
    },
    {
      get label() {
        return window['$t']('ui.arrowShape')
      },
      value: 'arrow'
    }
  ]
}
