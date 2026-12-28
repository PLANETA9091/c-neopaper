package dev.cim.live;

/** Native progress transport must preserve original >=1 completion semantics. */
public final class NativeInstantMiningSelfTest {
    public static void main(String[] args){
        float[] inputs={0f,0.08333334f,0.5f,1f,2f,Float.MAX_VALUE,Float.POSITIVE_INFINITY};
        for(float input:inputs){
            float encoded=NativeMiningProgress.transport(input);
            if(!Float.isFinite(encoded)||(input>=1f)!=(encoded>=1f)||
                (Float.isFinite(input)&&Float.compare(input,encoded)!=0))
                throw new AssertionError("incorrect native progress transport "+input);
        }
        for(float input:new float[]{Float.NaN,Float.NEGATIVE_INFINITY,-1f}){
            float encoded=NativeMiningProgress.transport(input);
            if(Float.isFinite(encoded)&&encoded>=0)throw new AssertionError("invalid input accepted "+input);
        }
        System.out.println("NATIVE_INSTANT_MINING_PROGRESS_PASS 10 cases; +Infinity => finite original immediate completion");
    }
}
