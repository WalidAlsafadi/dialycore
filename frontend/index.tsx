import React from 'react';
import ReactDOM from 'react-dom/client';
import './index.css';

// The staff build must not contain the FastAPI pages or their stored token, so the unused import is compiled out.
const App = import.meta.env.MODE === "staff" ? null : React.lazy(() => import('./App'));
const StaffWorkflow = React.lazy(() => import('./pages/StaffWorkflow'));
const rootElement = document.getElementById('root');
if (!rootElement) {
  throw new Error("Could not find root element to mount to");
}

const root = ReactDOM.createRoot(rootElement);
root.render(
  <React.StrictMode>
    <React.Suspense fallback={<p role="status">Loading DialyCore…</p>}>
      {App ? <App /> : <StaffWorkflow />}
    </React.Suspense>
  </React.StrictMode>
);
