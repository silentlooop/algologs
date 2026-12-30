import { useRef } from 'react';

const LENGTH = 6;

/** Six single-digit boxes that behave like one field: typing advances, paste and autofill fill all. */
export default function OtpInput({ value, onChange, disabled }) {
  const boxes = useRef([]);

  const focus = (index) => boxes.current[Math.max(0, Math.min(index, LENGTH - 1))]?.focus();

  const write = (index, text) => {
    const digits = text.replace(/\D/g, '');
    const next = (value.slice(0, index) + digits + value.slice(index + digits.length)).slice(0, LENGTH);
    onChange(next);
    focus(index + digits.length);
  };

  return (
    <div className="flex justify-between gap-2">
      {Array.from({ length: LENGTH }, (_, index) => (
        <input
          key={index}
          ref={(node) => {
            boxes.current[index] = node;
          }}
          aria-label={`Digit ${index + 1}`}
          inputMode="numeric"
          autoComplete={index === 0 ? 'one-time-code' : 'off'}
          autoFocus={index === 0}
          disabled={disabled}
          value={value[index] ?? ''}
          onFocus={(event) => event.target.select()}
          onChange={(event) => {
            const typed = event.target.value;
            if (!typed) onChange(value.slice(0, index) + value.slice(index + 1));
            // A filled box reports old + new digit; keep only the new one.
            else write(index, typed.length === 2 && value[index] ? typed.replace(value[index], '') : typed);
          }}
          onPaste={(event) => {
            event.preventDefault();
            write(0, event.clipboardData.getData('text'));
          }}
          onKeyDown={(event) => {
            if (event.key === 'Backspace' && !value[index]) focus(index - 1);
          }}
          className="h-12 w-full min-w-0 rounded-sm border border-cream-border bg-white/60 text-center text-lg text-ink outline-none transition-colors duration-150 focus:border-[#5f6f5b] disabled:opacity-60"
        />
      ))}
    </div>
  );
}
