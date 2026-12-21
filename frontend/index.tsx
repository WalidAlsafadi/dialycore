import React from 'react';
import ReactDOM from 'react-dom/client';
import App from './App';
import './index.css';

const StaffWorkflow = React.lazy(() => import('./pages/StaffWorkflow'));
const rootElement = document.getElementById('root');
if (!rootElement) {
  throw new Error("Could not find root element to mount to");
}

const root = ReactDOM.createRoot(rootElement);
root.render(
  <React.StrictMode>
    {import.meta.env.MODE === "staff" ? (
      <React.Suspense fallback={<p role="status">Loading DialyCore…</p>}>
        <StaffWorkflow />
      </React.Suspense>
    ) : <App />}
  </React.StrictMode>
);
