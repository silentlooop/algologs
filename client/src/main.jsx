import React from 'react';
import ReactDOM from 'react-dom/client';
import { BrowserRouter } from 'react-router-dom';
import App from './App';
import './index.css';
import { AlgorithmProvider } from './context/AlgorithmContext';

ReactDOM.createRoot(document.getElementById('root')).render(
  <React.StrictMode>
    <AlgorithmProvider>
      <BrowserRouter>
        <App />
      </BrowserRouter>
    </AlgorithmProvider>
  </React.StrictMode>,
);
