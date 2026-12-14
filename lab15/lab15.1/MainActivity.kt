package com.example.kotlin_auth5_klicker_fb

import android.content.Intent
import androidx.appcompat.app.AppCompatActivity
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.Toast
import com.google.android.gms.tasks.OnCompleteListener
import com.google.firebase.auth.AuthResult
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase

class MainActivity : AppCompatActivity() {

    var fbAuth = FirebaseAuth.getInstance()
    lateinit var _db: DatabaseReference

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        var btnLogin = findViewById<Button>(R.id.btnLogin)
        var counter = 0
        btnLogin.setOnClickListener {view ->

            signIn(view,"robotland2@gmail.com", "12345678990robotland")
            signIn(view, "test@test.io","123456")


            val myRef = FirebaseDatabase.getInstance("https://trofimenkokotlin-default-rtdb.asia-southeast1.firebasedatabase.app/").reference
            myRef.child("counter").setValue(counter)
            counter++

            val myToast = Toast.makeText(this, "!!!", Toast.LENGTH_SHORT)
            myToast.show()

        }

    }


    fun signIn(view: View, email: String, password: String){

        val myToast = Toast.makeText(this, "email="+email+" pas="+password, Toast.LENGTH_SHORT)
        myToast.show()


        fbAuth.signInWithEmailAndPassword(email, password).addOnCompleteListener(this, OnCompleteListener<AuthResult> { task ->
            if(task.isSuccessful){

                val myToast = Toast.makeText(this, "done!", Toast.LENGTH_SHORT)
                myToast.show()

            }else{
                val myToast = Toast.makeText(this, "failed :-(", Toast.LENGTH_SHORT)
                myToast.show()
            }
        })

    }

}
