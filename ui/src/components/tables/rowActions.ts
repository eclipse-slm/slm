/**
 * One entry of a RowActionsMenu. An entry is either an action, a submenu (children), a subheader (header) or a
 * divider. Entries with hidden: true are left out, so callers can write conditions inline.
 */
export interface RowAction {
  key?: string;
  title?: string;
  icon?: string;
  // Icon at the end of the entry, e.g. a check mark for an active state
  appendIcon?: string;
  // Vuetify theme colour of the entry, e.g. 'error' for destructive actions
  color?: string;
  disabled?: boolean;
  hidden?: boolean;
  header?: boolean;
  divider?: boolean;
  onClick?: () => void;
  children?: RowAction[];
}
