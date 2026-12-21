/**
 * One entry of a RowActionsMenu. An entry is either an action, a submenu (children), a subheader (header) or a
 * divider. Entries with hidden: true are left out, so callers can write conditions inline.
 */
export interface RowAction {
  key?: string;
  title?: string;
  icon?: string;
  // Vuetify theme colour of the entry's icon, e.g. 'error' for destructive actions or an installed state
  color?: string;
  disabled?: boolean;
  // Shown on hover, also when the entry is disabled (e.g. why it cannot be used)
  tooltip?: string;
  hidden?: boolean;
  header?: boolean;
  divider?: boolean;
  onClick?: () => void;
  children?: RowAction[];
}
