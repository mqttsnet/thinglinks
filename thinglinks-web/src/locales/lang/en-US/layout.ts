export default {
  footer: { onlinePreview: 'Preview', onlineDocument: 'Documentation' },
  header: {
    switchOrgTips: {
      title: 'Notes',
      user: '1. User: your account. Each person has exactly one user record on the platform, identified by unique information such as mobile number, ID card or login name.',
      employee: '2. Employee: holds the business fields of a user.',
      unit: '3. Unit: an employee can belong to several units or departments in an enterprise. If only a department is assigned, its parent unit is shown here.',
      department:
        '4. Department: a department must be placed under a unit, not under the root node.',
    },
    orgTypeCompany: 'Unit',
    orgTypeDept: 'Department',
    noEnterprise: 'No enterprise',
    setDefaultConfirm: 'Set "{value}" as the default enterprise?',
    setDefaultConfirmContent: 'You will enter this enterprise the next time you sign in.',
    noticeDate: 'Date: {value}',
    noticePublisher: 'Publisher: {value}',
    switchOrg: 'Switch Organization',
    switchOrgConfirm: 'Switch organization?',
    unit: 'Unit',
    department: 'Department',
    // user dropdown
    registeredEnterprise: 'Register Enterprise',
    dropdownItemDoc: 'Documentation',
    dropdownItemDocFrontEnd: 'Frontend Docs',
    dropdownItemLoginOut: 'Log Out',
    dropdownProfile: 'Profile',

    enterprise: 'Enterprise',
    switchingCompanies: 'Switch Enterprise & Organization',
    setAsDefault: 'Set as Default',
    switchingCompaniesTips: {
      title: 'Notes',
      content: [
        '1. User: your account. Each person has exactly one user record on the platform, identified by unique information such as mobile number, ID card or login name. The user ID is similar to the unionId on WeChat.',
        '2. Employee: a user who belongs to a tenant is an employee of that tenant. A user can belong to several tenants, with one user record and one employee record per tenant. The employee ID is similar to the openId on WeChat.',
        '3. Enterprise: that is, a tenant. A user can belong to several enterprises and enters the default one when signing in.',
        '4. Unit: an employee can belong to several units in an enterprise. An employee can be attached directly to a unit or to a department; a department is recommended.',
        '5. Department: an employee can belong to several departments in an enterprise.',
      ],
    },
    disabledTips: '(Disabled)',
    defaultTips: '(Default)',
    setDefaultTips: 'Set "{value}" as the default enterprise?',
    setDefaultTipsContent:
      'This takes effect immediately. You will enter this enterprise the next time you sign in.',
    switchTenantTips: 'Cannot switch to this enterprise. Select an active one.',
    tenantDisabledTips: 'This enterprise is disabled',
    employeeDisabledTips:
      'Your account in this enterprise is disabled. Contact the enterprise administrator.',
    selectOrgTips: 'Select an organization',
    switchTenantConfirmTips: 'Switch to enterprise {value}?',
    switchTenantTipsContent: 'Switched',
    currentTips: '(Current)',
    tooltipErrorLog: 'Error log',
    tooltipLock: 'Lock screen',
    tooltipNotify: 'Notifications',

    tooltipEntryFull: 'Full Screen',
    tooltipExitFull: 'Exit Full Screen',

    // lock
    lockScreenPassword: 'Lock Screen Password',
    lockScreen: 'Lock Screen',
    lockScreenBtn: 'Lock',

    home: 'Home',
  },
  multipleTab: {
    reload: 'Reload',
    close: 'Close Tab',
    closeLeft: 'Close Left Tabs',
    closeRight: 'Close Right Tabs',
    closeOther: 'Close Other Tabs',
    closeAll: 'Close All Tabs',
  },
  setting: {
    defaultWatermark: 'Confidential',
    // content mode
    contentModeFull: 'Full',
    contentModeFixed: 'Fixed width',
    // topMenu align
    topMenuAlignLeft: 'Left',
    topMenuAlignRight: 'Center',
    topMenuAlignCenter: 'Right',
    // menu trigger
    menuTriggerNone: 'Hidden',
    menuTriggerBottom: 'Bottom',
    menuTriggerTop: 'Top',
    // menu type
    menuTypeSidebar: 'Left menu mode',
    menuTypeMixSidebar: 'Left menu mixed mode',
    menuTypeMix: 'Top menu mixed mode',
    menuTypeTopMenu: 'Top menu mode',

    on: 'On',
    off: 'Off',
    minute: 'Minutes',

    operatingTitle: 'Done',
    operatingContent: 'Copied. Edit the configuration in src/settings/projectSetting.ts.',
    resetSuccess: 'Reset',

    copyBtn: 'Copy',
    clearBtn: 'Clear cache and go to login',

    drawerTitle: 'Project Settings',

    darkMode: 'Theme',
    navMode: 'Navigation mode',
    interfaceFunction: 'Interface function',
    interfaceDisplay: 'Interface display',
    animation: 'Animation',
    splitMenu: 'Split menu',
    closeMixSidebarOnChange: 'Switch page to close menu',

    sysTheme: 'System theme',
    headerTheme: 'Header theme',
    sidebarTheme: 'Menu theme',

    menuDrag: 'Drag sidebar',
    menuSearch: 'Menu search',
    menuAccordion: 'Sidebar accordion',
    menuCollapse: 'Collapse menu',
    collapseMenuDisplayName: 'Collapse menu display name',
    topMenuLayout: 'Top menu layout',
    menuCollapseButton: 'Menu collapse button',
    contentMode: 'Content area width',
    expandedMenuWidth: 'Expanded menu width',

    breadcrumb: 'Breadcrumbs',
    breadcrumbIcon: 'Breadcrumbs Icon',
    tabs: 'Tabs',
    tabDetail: 'Tab detail page',
    tabsQuickBtn: 'Tabs quick button',
    tabsRedoBtn: 'Tabs redo button',
    tabsFoldBtn: 'Tabs fold button',
    tabsTheme: 'Tabs style',
    tabsThemeSmooth: 'Smooth',
    tabsThemeCard: 'Card',
    tabsThemeSimple: 'Simple',
    sidebar: 'Sidebar',
    header: 'Header',
    footer: 'Footer',
    fullContent: 'Full content',
    grayMode: 'Gray mode',
    colorWeak: 'Color weak mode',
    backgroundWatermark: 'Background watermark',

    progress: 'Progress',
    switchLoading: 'Switch loading',
    switchAnimation: 'Switch animation',
    animationType: 'Animation type',

    autoScreenLock: 'Auto screen lock',
    notAutoScreenLock: 'Not auto lock',

    fixedHeader: 'Fixed header',
    fixedSideBar: 'Fixed sidebar',

    mixSidebarTrigger: 'Mixed menu trigger',
    triggerHover: 'Hover',
    triggerClick: 'Click',

    mixSidebarFixed: 'Fixed expanded menu',
  },
};
