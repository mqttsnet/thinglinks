export const axisConfig = {
  // X轴位置
  xposition: [
    {
      get label() {
        return window['$t']('ui.posTop')
      },
      value: 'top'
    },
    {
      get label() {
        return window['$t']('ui.posBottom')
      },
      value: 'bottom'
    }
  ],
  // Y轴位置
  yposition: [
    {
      get label() {
        return window['$t']('ui.posLeft')
      },
      value: 'left'
    },
    {
      get label() {
        return window['$t']('ui.posRight')
      },
      value: 'right'
    }
  ],
  // 线条
  splitLint: {
    lineStyle: {
      type: [
        {
          get label() {
            return window['$t']('ui.lineSolid')
          },
          value: 'solid'
        },
        {
          get label() {
            return window['$t']('ui.lineDashed')
          },
          value: 'dashed'
        },
        {
          get label() {
            return window['$t']('ui.lineDotted')
          },
          value: 'dotted'
        }
      ]
    }
  },
  // 视觉映射
  visualMap: {
    orient: [
      {
        get label() {
          return window['$t']('ui.orientUpright')
        },
        value: 'vertical'
      },
      {
        get label() {
          return window['$t']('ui.horizontal')
        },
        value: 'horizontal'
      }
    ]
  }
}
