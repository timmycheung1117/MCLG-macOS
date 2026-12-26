import java.io.DataInputStream;
import java.util.Arrays;

// Read the short-lived game token from a private pipe, outside the process argument list.
public final class SessionBridge {
    public static void main(String[] args)throws Exception{
        String main=args[0];
        String[] gameArgs=Arrays.copyOfRange(args,1,args.length+2);
        gameArgs[args.length-1]="--accessToken";
        gameArgs[args.length]=new DataInputStream(System.in).readUTF();
        Class.forName(main).getMethod("main",String[].class).invoke(null,(Object)gameArgs);
    }
}
