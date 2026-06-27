/** @type {import('tailwindcss').Config} */
export default {
  content: ['./index.html', './src/**/*.{js,jsx}'],
  theme: {
    extend: {
      colors: {
        cream: '#F7F4EC',
        'cream-border': '#D8CFBF',
        sky: '#EAF2F7',
        mist: '#F6F0E1',
        sand: '#D1B38B',
        peach: '#F2D7C8',
        olive: '#7E8F6A',
        ink: '#26211D',
        'ink-secondary': '#675E57',
        'ink-muted': '#9A9187',
        accent: '#9E8360',
        danger: '#B96A52',
        'code-bg': '#20201E',
      },
      fontFamily: {
        sans: ['"Geist Sans"', 'sans-serif'],
        display: ['"Geist Pixel Square"', 'monospace'],
        mono: ['"Geist Pixel Square"', 'monospace'],
        'geist-pixel-square': ['"Geist Pixel Square"', 'monospace'],
      },
      keyframes: {
        fadeIn: {
          '0%': { opacity: '0', transform: 'translateY(8px)' },
          '100%': { opacity: '1', transform: 'translateY(0)' },
        },
        spin: {
          to: { transform: 'rotate(360deg)' },
        },
      },
      animation: {
        'fade-in': 'fadeIn 300ms ease-out forwards',
        spin: 'spin 1s linear infinite',
      },
    },
  },
  plugins: [],
};
