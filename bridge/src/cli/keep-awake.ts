import { spawn } from 'node:child_process';

/**
 * Asks Windows not to go to sleep while a recording runs, because a sleeping PC
 * records nothing. The screen can still turn off. A small PowerShell helper holds
 * the request (SetThreadExecutionState, the call video players use), and quits by
 * itself if this process ends without letting go. Changes no settings.
 *
 * Returns the function that lets the PC sleep again, or null when this isn't Windows
 * or the request didn't take.
 */
export async function keepAwake(): Promise<(() => void) | null> {
  if (process.platform !== 'win32') return null;

  const script = [
    `$sig = '[DllImport("kernel32.dll")] public static extern uint SetThreadExecutionState(uint esFlags);'`,
    `$power = Add-Type -MemberDefinition $sig -Name Power -Namespace KeepAwake -PassThru`,
    // ES_CONTINUOUS | ES_SYSTEM_REQUIRED: hold until this thread ends.
    `if ($power::SetThreadExecutionState([uint32]2147483649) -eq 0) { exit 1 }`,
    `Write-Output 'awake'`,
    `while (Get-Process -Id ${process.pid} -ErrorAction SilentlyContinue) { Start-Sleep -Seconds 15 }`,
  ].join('\n');
  // -EncodedCommand sidesteps every quoting rule between Node and PowerShell.
  const encoded = Buffer.from(script, 'utf16le').toString('base64');
  const child = spawn('powershell.exe', ['-NoProfile', '-NonInteractive', '-EncodedCommand', encoded], {
    stdio: ['ignore', 'pipe', 'ignore'],
    windowsHide: true,
  });

  const awake = await new Promise<boolean>((resolve) => {
    const timer = setTimeout(() => resolve(false), 20_000);
    const settle = (value: boolean) => {
      clearTimeout(timer);
      resolve(value);
    };
    child.once('error', () => settle(false));
    child.once('exit', () => settle(false));
    child.stdout.on('data', (data: Buffer) => {
      if (data.toString().includes('awake')) settle(true);
    });
  });
  if (!awake) {
    child.kill();
    return null;
  }
  return () => {
    child.kill();
  };
}
