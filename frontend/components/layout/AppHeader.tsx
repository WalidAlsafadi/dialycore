import { useEffect, useRef, useState } from "react";
import { ChevronDown, LogOut, Menu, ShieldCheck, X, type LucideIcon } from "lucide-react";
import { BrandLogo } from "../auth/BrandPanel";
import { Button } from "../ui/button";

export type NavItem = { id: string; label: string; icon: LucideIcon };

/** The original bar held these four. Workspaces added since are grouped under "More". */
const original = ["dashboard", "patients", "scheduling", "reporting"];

/** The original DialyCore top bar, driven by hash links. */
export function AppHeader({ items, activeId, name, role, busy, onSelect, onLogout }: {
  items: NavItem[]; activeId: string; name: string; role: string; busy: boolean;
  onSelect: (id: string) => void; onLogout: () => void;
}) {
  const [mobileOpen, setMobileOpen] = useState(false);
  const [userOpen, setUserOpen] = useState(false);
  const [moreOpen, setMoreOpen] = useState(false);
  const userMenu = useRef<HTMLDivElement>(null);
  const moreMenu = useRef<HTMLDivElement>(null);
  const primary = items.filter(({ id }) => original.includes(id));
  // An account with none of the original pages sees its own items directly.
  const bar = primary.length ? primary : items;
  const extra = items.filter((item) => !bar.includes(item));

  useEffect(() => {
    const outside = (event: MouseEvent) => {
      if (userMenu.current && !userMenu.current.contains(event.target as Node)) setUserOpen(false);
      if (moreMenu.current && !moreMenu.current.contains(event.target as Node)) setMoreOpen(false);
    };
    document.addEventListener("mousedown", outside);
    return () => document.removeEventListener("mousedown", outside);
  }, []);

  useEffect(() => { setMobileOpen(false); setUserOpen(false); setMoreOpen(false); }, [activeId]);

  const links = (shown: NavItem[], mobile: boolean) => shown.map(({ id, label, icon: Icon }) => (
    <a key={id} href={`#/${id}`} onClick={() => onSelect(id)} aria-current={activeId === id ? "page" : undefined}
      className={mobile
        ? `flex items-center gap-3 px-4 py-3 text-sm font-medium transition-all ${activeId === id
          ? "bg-primary/10 text-primary border-l-2 border-l-primary" : "text-foreground hover:bg-muted"}`
        : `flex shrink-0 items-center gap-2 px-4 py-2 text-sm md:text-base font-medium transition-all duration-200 border-b-2 ${activeId === id
          ? "border-primary text-primary" : "border-transparent text-muted-foreground hover:text-foreground"}`}>
      <Icon className="h-5 w-5" aria-hidden="true" />{label}
    </a>
  ));

  return (
    <header className="no-print sticky top-0 z-10 border-b bg-background shadow-sm">
      <div className="flex h-16 sm:h-20 items-center justify-between px-4 sm:px-6">
        <div className="flex items-center"><BrandLogo compact /></div>
        <nav aria-label="Clinical workspaces" className="hidden flex-1 items-center gap-1 md:flex md:mx-8">
          {links(bar, false)}
          {!!extra.length && (
            <div ref={moreMenu} className="relative">
              <button type="button" onClick={() => setMoreOpen(!moreOpen)} aria-expanded={moreOpen}
                className={`flex items-center gap-2 px-4 py-2 text-sm md:text-base font-medium transition-all duration-200 border-b-2 ${
                  extra.some(({ id }) => id === activeId)
                    ? "border-primary text-primary" : "border-transparent text-muted-foreground hover:text-foreground"}`}>
                More<ChevronDown className="h-4 w-4" aria-hidden="true" />
              </button>
              {moreOpen && (
                <div className="absolute left-0 mt-2 w-56 rounded-lg bg-background border border-border shadow-lg py-2 z-50">
                  {links(extra, true)}
                </div>
              )}
            </div>
          )}
        </nav>
        <div className="ml-auto flex items-center gap-2 sm:gap-4">
          <div ref={userMenu} className="relative">
            <button type="button" onClick={() => setUserOpen(!userOpen)} title={name} aria-label="Account menu"
              aria-expanded={userOpen}
              className="h-10 w-10 rounded-full bg-primary hover:bg-primary/90 text-white font-bold text-sm transition-colors flex items-center justify-center flex-shrink-0">
              {name.replace(/^Demo /, "").charAt(0).toUpperCase() || "U"}
            </button>
            {userOpen && (
              <div className="absolute right-0 mt-2 w-52 rounded-lg bg-background border border-border shadow-lg py-2 z-50">
                <div className="px-4 py-2 border-b border-border">
                  <p className="text-sm font-semibold text-foreground">{name}</p>
                  <p className="text-xs text-muted-foreground capitalize">{role}</p>
                </div>
                <a href="#/account" className="flex items-center gap-2 px-4 py-2 text-sm hover:bg-muted">
                  <ShieldCheck className="h-4 w-4" aria-hidden="true" />Account security
                </a>
                <button type="button" disabled={busy} onClick={onLogout}
                  className="w-full flex items-center gap-2 px-4 py-2 text-sm text-destructive hover:bg-destructive/10 transition-colors">
                  <LogOut className="h-4 w-4" aria-hidden="true" />Sign out
                </button>
              </div>
            )}
          </div>
          <Button variant="ghost" size="sm" onClick={() => setMobileOpen(!mobileOpen)}
            aria-label="Menu" aria-expanded={mobileOpen} className="md:hidden text-primary h-10 w-10">
            {mobileOpen ? <X className="h-5 w-5" /> : <Menu className="h-5 w-5" />}
          </Button>
        </div>
      </div>
      {mobileOpen && (
        <nav aria-label="Clinical workspaces" className="border-t bg-background md:hidden">
          <div className="flex flex-col">{links(items, true)}</div>
        </nav>
      )}
    </header>
  );
}
