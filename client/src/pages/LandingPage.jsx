import { useEffect, useState } from 'react';
import { useLocation, useNavigate } from 'react-router-dom';
import Editor from '@monaco-editor/react';
import { IconAlertTriangle, IconArrowRight, IconPlayerPlay } from '@tabler/icons-react';
import { createAnalysis, toAlgorithmTypeHint } from '../api/analyses';
import Button from '../components/Button';
import Card from '../components/Card';
import CardHeader from '../components/CardHeader';
import Eyebrow from '../components/Eyebrow';
import LoadingSpinner from '../components/LoadingSpinner';
import SectionHeader from '../components/SectionHeader';
import { useAlgorithm } from '../context/AlgorithmContext';
import { useAuth } from '../context/AuthContext';

const exampleCode = `public class BubbleSort {
    public static void solve(int[] arr) {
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
    const { hash } = useLocation();
    const { user, openSignIn } = useAuth();
    const { submittedCode, setSubmittedCode, algorithmType, setAlgorithmType } = useAlgorithm();
    const [code, setCode] = useState(submittedCode || exampleCode);
    const [selectedType, setSelectedType] = useState(algorithmType || 'Auto-detect');
    const [isLoading, setIsLoading] = useState(false);
    const [submitError, setSubmitError] = useState(null);

    // In-app navigation to "/#analyze" (e.g. "Back to editor") does not scroll by itself.
    useEffect(() => {
        if (hash === '#analyze') {
            document.getElementById('analyze')?.scrollIntoView();
        }
    }, [hash]);

    const handleAnalyze = async () => {
        if (isLoading) {
            return;
        }

        const normalizedCode = code.trim() || exampleCode;
        setIsLoading(true);
        setSubmitError(null);
        setSubmittedCode(normalizedCode);
        setAlgorithmType(selectedType);

        try {
            const { publicId } = await createAnalysis({
                code: normalizedCode,
                algorithmTypeHint: toAlgorithmTypeHint(selectedType),
            });
            navigate(`/results/${publicId}`);
        } catch (error) {
            setSubmitError({
                message: error.message || 'Could not start the analysis. Please try again.',
                rateLimited: error.status === 429,
            });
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
                    <Eyebrow>FOR DSA LEARNERS & ENGINEERS</Eyebrow>
                    <h1 className="mt-3 font-sans text-4xl font-medium leading-[0.95] tracking-tighter text-ink sm:text-6xl lg:text-6xl">
                        understand your code, <em>deeply</em>.
                    </h1>
                    <p className="mt-4 max-w-[540px] font-geist-pixel-square text-base leading-7 tracking-tight text-ink-secondary sm:text-lg">
                        paste any Java algorithm. get time complexity, space complexity, step-by-step visualization, and
                        optimization suggestions instantly.
                    </p>
                    <div className="mt-6 flex flex-wrap justify-center gap-3">
                        <Button href="#analyze" size="lg">
                            Analyze your code <IconArrowRight size={16} stroke={1.8} />
                        </Button>

                    </div>
                </div>
                
            </section>

            <section id="analyze" className="mx-auto max-w-5xl px-6 py-20 sm:px-8">
                <SectionHeader
                    className="mb-8"
                    eyebrow="Sandbox"
                    title="analyze your Java algorithm"
                    actions={
                        <Button onClick={handleAnalyze} disabled={isLoading} className="hidden sm:inline-flex">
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
                        </Button>
                    }
                />

                <Card>
                    <CardHeader
                        title="Java Code"
                        subtitle="Paste, edit, and run the analyzer from here."
                        actions={
                            <Button variant="link" onClick={handleExample}>
                                Load example
                            </Button>
                        }
                    />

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
                    <p className="mt-2 text-[0.75rem] tracking-tight text-ink-muted">
                        Your class must have one method named <code className="font-geist-pixel-square text-ink-secondary">solve</code>. Helpers can have any name.
                    </p>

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

                        <Button size="field" onClick={handleAnalyze} disabled={isLoading} className="w-full sm:w-auto">
                            {isLoading ? (
                                <>
                                    <LoadingSpinner />
                                    <span>analyzing...</span>
                                </>
                            ) : (
                                'Analyze Algorithm →'
                            )}
                        </Button>
                    </div>

                    {submitError ? (
                        <div
                            role="alert"
                            className="mt-4 flex items-start gap-2 rounded-sm border border-danger/40 bg-danger/5 px-3 py-2.5 text-[0.85rem] tracking-tight text-danger"
                        >
                            <IconAlertTriangle size={16} stroke={1.8} className="mt-0.5 shrink-0" />
                            <div>
                                <p>{submitError.message}</p>
                                {submitError.rateLimited && !user ? (
                                    <Button variant="link" className="mt-1" onClick={openSignIn}>
                                        Sign in for higher limits
                                    </Button>
                                ) : null}
                            </div>
                        </div>
                    ) : null}
                </Card>
            </section>
        </div>
    );
}
