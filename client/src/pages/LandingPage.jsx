import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import Editor from '@monaco-editor/react';
import { IconArrowRight, IconPlayerPlay } from '@tabler/icons-react';
import { analyzeCode } from '../api/analyzeCode';
import LoadingSpinner from '../components/LoadingSpinner';
import { useAlgorithm } from '../context/AlgorithmContext';

const exampleCode = `public class BubbleSort {
    public static void bubbleSort(int[] arr) {
        int n = arr.length;
        for (int i = 0; i < n - 1; i++) {
            for (int j = 0; j < n - i - 1; j++) {
                if (arr[j] > arr[j + 1]) {
                    int temp = arr[j];
                    arr[j] = arr[j + 1];
                    arr[j + 1] = temp;
                }
            }
        }
    }
}`;

const algorithmOptions = ['Auto-detect', 'Sorting', 'Searching', 'Graph', 'Dynamic Programming', 'Recursion'];

export default function LandingPage() {
    const navigate = useNavigate();
    const { submittedCode, setSubmittedCode, algorithmType, setAlgorithmType, setAnalysisResults } = useAlgorithm();
    const [code, setCode] = useState(submittedCode || exampleCode);
    const [selectedType, setSelectedType] = useState(algorithmType || 'Auto-detect');
    const [isLoading, setIsLoading] = useState(false);

    const handleAnalyze = async () => {
        if (isLoading) {
            return;
        }

        const normalizedCode = code.trim() || exampleCode;
        setIsLoading(true);

        try {
            const result = await analyzeCode(normalizedCode, selectedType);
            setSubmittedCode(normalizedCode);
            setAlgorithmType(selectedType);
            setAnalysisResults(result);
            navigate('/results');
        } finally {
            setIsLoading(false);
        }
    };

    const handleExample = () => {
        setCode(exampleCode);
        setSelectedType('Sorting');
    };

    return (
        <div className="relative overflow-hidden bg-transparent">
            <section
                data-hero
                style={{ backgroundImage: "url('/bg.png')", backgroundSize: 'cover', backgroundPosition: 'center', backgroundRepeat: 'no-repeat' }}
                className="relative flex min-h-screen w-full items-center justify-center overflow-hidden px-6">
                <div className="mx-auto flex max-w-3xl -mt-20 flex-col items-center text-center">
                    <p className="text-[0.8rem] uppercase tracking-tight text-ink-muted">FOR DSA LEARNERS & ENGINEERS</p>
                    <h1 className="mt-3 font-sans text-4xl font-medium leading-[0.95] tracking-tighter text-ink sm:text-6xl lg:text-6xl">
                        understand your code, <em>deeply</em>.
                    </h1>
                    <p className="mt-4 max-w-[540px] font-geist-pixel-square text-base leading-7 tracking-tight text-ink-secondary sm:text-lg">
                        paste any Java algorithm. get time complexity, space complexity, step-by-step visualization, and
                        optimization suggestions instantly.
                    </p>
                    <div className="mt-6 flex flex-wrap justify-center gap-3">
                        <a
                            href="#analyze"
                            className="inline-flex items-center justify-center rounded-sm border border-black bg-black px-6 py-3 text-base font-semibold text-white tracking-tight transition-colors duration-150 hover:bg-transparent hover:text-black"
                        >
                            Analyze your code <IconArrowRight size={16} stroke={1.8} className="ml-2" />
                        </a>

                    </div>
                </div>
                
            </section>

            <section id="analyze" className="mx-auto max-w-5xl px-6 py-20 sm:px-8">
                <div className="mb-8 flex flex-col gap-4 border-b border-cream-border pb-6 sm:flex-row sm:items-end sm:justify-between">
                    <div>
                        <p className="text-[0.8rem] uppercase tracking-tight text-ink-muted">Sandbox</p>
                        <h2 className="mt-2 font-sans text-2xl font-bold tracking-tighter text-ink sm:text-3xl">
                            analyze your Java algorithm
                        </h2>
                    </div>
                    <button
                        type="button"
                        onClick={handleAnalyze}
                        disabled={isLoading}
                        className="hidden shrink-0 items-center gap-2 rounded-sm border border-black bg-black px-5 py-3 text-sm font-semibold tracking-tight text-white transition-colors duration-150 hover:bg-transparent hover:text-black disabled:cursor-not-allowed disabled:opacity-80 sm:inline-flex"
                    >
                        {isLoading ? (
                            <>
                                <LoadingSpinner />
                                <span>analyzing...</span>
                            </>
                        ) : (
                            <>
                                <IconPlayerPlay size={16} stroke={1.8} />
                                <span>Analyze Algorithm</span>
                            </>
                        )}
                    </button>
                </div>

                <div className="rounded-lg border border-cream-border bg-white/50 p-5 backdrop-blur-[2px] sm:p-6">
                    <div className="mb-4 flex items-start justify-between gap-4 border-b border-cream-border pb-4">
                        <div>
                            <div className="text-[0.82rem] font-medium tracking-tight text-ink-secondary">Java Code</div>
                            <div className="mt-1 text-[0.75rem] tracking-tight text-ink-muted">
                                Paste, edit, and run the analyzer from here.
                            </div>
                        </div>
                        <button
                            type="button"
                            onClick={handleExample}
                            className="shrink-0 text-[0.85rem] font-semibold tracking-tight text-[#4f5d4a] transition-colors duration-150 hover:text-ink"
                        >
                            Load example
                        </button>
                    </div>

                    <div className="overflow-hidden rounded-md border border-cream-border bg-code-bg">
                        <Editor
                            height="380px"
                            defaultLanguage="java"
                            language="java"
                            theme="vs-dark"
                            value={code}
                            onChange={(value) => setCode(value ?? '')}
                            options={{
                                minimap: { enabled: false },
                                fontFamily: "Menlo, Monaco, 'Courier New', monospace",
                                fontSize: 14,
                                wordWrap: 'on',
                                automaticLayout: true,
                                scrollBeyondLastLine: false,
                                padding: { top: 16, bottom: 16 },
                            }}
                        />
                    </div>

                    <div className="mt-5 flex flex-col gap-4 sm:flex-row sm:items-end">
                        <label className="block flex-1">
                            <span className="mb-2 block text-[0.82rem] font-medium tracking-tight text-ink-secondary">
                                Algorithm type (optional)
                            </span>
                            <select
                                value={selectedType}
                                onChange={(event) => setSelectedType(event.target.value)}
                                className="h-11 w-full rounded-sm border border-cream-border bg-white/60 px-3 text-[0.9rem] tracking-tight text-ink outline-none transition-colors duration-150 focus:border-[#5f6f5b]"
                            >
                                {algorithmOptions.map((option) => (
                                    <option key={option} value={option}>
                                        {option}
                                    </option>
                                ))}
                            </select>
                        </label>

                        <button
                            type="button"
                            onClick={handleAnalyze}
                            disabled={isLoading}
                            className="inline-flex h-11 w-full items-center justify-center gap-2 rounded-sm border border-black bg-black px-6 text-[0.9rem] font-semibold tracking-tight text-white transition-colors duration-150 hover:bg-transparent hover:text-black disabled:cursor-not-allowed disabled:opacity-80 sm:w-auto"
                        >
                            {isLoading ? (
                                <>
                                    <LoadingSpinner />
                                    <span>analyzing...</span>
                                </>
                            ) : (
                                'Analyze Algorithm →'
                            )}
                        </button>
                    </div>
                </div>
            </section>
        </div>
    );
}
