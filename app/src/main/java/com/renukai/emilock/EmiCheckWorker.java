
package com.renukai.emilock;

import android.content.Context;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

public class EmiCheckWorker extends Worker {

    public EmiCheckWorker(
            @NonNull Context context,
            @NonNull WorkerParameters params) {
        super(context, params);
    }

    @NonNull
    @Override
    public Result doWork() {

        EmiServer.Response response =
                EmiSync.checkBlocking(getApplicationContext());

        Log.i("EMILock", "Worker result: " + response.result);

        return response.result == EmiServer.Result.ERROR
                ? Result.retry()
                : Result.success();
    }
}
